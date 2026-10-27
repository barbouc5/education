package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.robot.scenario.preparation.*;
import static com.scholarmba.ai.robot.scenario.preparation.PreparationContracts.*;
import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.catalog.admin.repository.*;
import com.scholarmba.ai.robot.catalog.admin.service.*;
import com.scholarmba.ai.robot.catalog.admin.dto.VersionedCatalogRequest;
import com.scholarmba.ai.robot.catalog.certification.*;
import com.scholarmba.ai.robot.catalog.project.*;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import com.scholarmba.ai.robot.model.*;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.scenario.service.*;
import com.scholarmba.ai.robot.scenario.controller.*;
import com.scholarmba.ai.robot.service.*;
import com.scholarmba.ai.robot.specification.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real PostgreSQL, real V4 Ed25519 verification and real Spring transaction advice. No Mockito. */
@EnabledIfSystemProperty(named = "edupilot.phase636a", matches = "true")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ScenarioPreparationPostgresIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("preparation_isolated").withUsername("preview_test").withPassword("preview_test");
    static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-000000000002");
    final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    final PreviewCodec codec = new PreviewCodec(json);
    JdbcTemplate jdbc;
    DataSourceTransactionManager manager;
    TransactionTemplate transaction;
    TestProjectRepository projects;
    RobotScenarioPersistenceRepository scenarios;
    RobotPlanPreviewRepository previews;
    RobotCatalogAdminWriteRepository locks;
    ProjectRobotCatalogAdminReadService reads;
    ProjectRobotCatalogService catalogs;
    CertificationRepository certifications;
    CertificationVerifier verifier;
    PreviewValidationService validation;
    RobotPlanPreviewService store;
    DraftScenarioCreationService drafts;
    ProjectRobotCatalogAdminService admin;
    KeyPair key;
    final ProjectAuthorizationService permissions = (actor, project, permission) -> {
        if ((!PROJECT.equals(project) && !OTHER.equals(project)) || actor.origin() != ActorIdentity.Origin.SIMULATED)
            throw new PreviewException(403, "PROJECT_PERMISSION_DENIED");
    };

    @BeforeAll void isolatedDatabaseAndServices() throws Exception {
        assertThat(POSTGRES.isShouldBeReused()).isFalse();
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var flyway = Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .locations("classpath:db/test-platform").load();
        assertThat(Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .locations("classpath:db/test-platform").target("9").load().migrate().migrationsExecuted).isEqualTo(9);
        var beforeMigration = new RobotScenarioPersistenceRepository(new JdbcTemplate(source));
        var historic = beforeMigration.createScenario(UUID.randomUUID(), PROJECT, "Pre V10", null);
        var oldSource = beforeMigration.createVersion(UUID.randomUUID(), historic.id(), PROJECT, 1, "Legacy", "{}", "old source", "a".repeat(64), 1);
        var oldEmpty = beforeMigration.createVersion(UUID.randomUUID(), historic.id(), PROJECT, 2, "No source", "{}", null, null, 1);
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(2);
        assertThat(beforeMigration.findVersionById(PROJECT, oldSource.id()).orElseThrow().robotSource()).isEqualTo("old source");
        assertThat(beforeMigration.findVersionById(PROJECT, oldEmpty.id()).orElseThrow().robotSource()).isNull();
        jdbc = new JdbcTemplate(source);
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("preparation_isolated");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.flyway_schema_history WHERE success AND version IS NOT NULL", Integer.class)).isEqualTo(11);
        System.out.println("PHASE636A PostgreSQL=" + jdbc.queryForObject("SHOW server_version", String.class)
                + " container=" + POSTGRES.getContainerId() + " image=" + POSTGRES.getDockerImageName());
        manager = new DataSourceTransactionManager(source); transaction = new TransactionTemplate(manager);
        projects = new TestProjectRepository(jdbc); scenarios = new RobotScenarioPersistenceRepository(jdbc);
        previews = new RobotPlanPreviewRepository(jdbc); locks = new RobotCatalogAdminWriteRepository(jdbc);
        var adminRepository = new RobotCatalogAdminRepository(jdbc);
        reads = new ProjectRobotCatalogAdminReadService(projects, adminRepository, new RobotResourceRegistryRepository(jdbc));
        key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var properties = new CertificationProperties(); properties.setRunnerId("isolated-runner");
        properties.setImageDigest("sha256:" + "b".repeat(64)); properties.setKeyId("isolated-key");
        properties.setPublicKey(Base64.getEncoder().encodeToString(key.getPublic().getEncoded()));
        verifier = new CertificationVerifier(properties, json); certifications = new CertificationRepository(jdbc);
        catalogs = new ProjectRobotCatalogService(projects, new RobotResourceRepository(jdbc), new ProjectRobotKeywordRepository(jdbc),
                new ProjectRobotProfileRepository(jdbc), reads, new CertifiedCatalogEligibilityService(certifications, verifier, json));
        validation = new PreviewValidationService(locks, previews, projects, catalogs, new BusinessUnderstandingValidator(),
                new BusinessToRobotMappingService(), new DeterministicRobotPlanAssembler(new RobotCapabilityRegistry(), new RobotPlanValidator()), codec);
        store = transactional(new RobotPlanPreviewService(() -> ACTOR, permissions, validation, previews, certifications, codec, Duration.ofMinutes(10)));
        drafts = service(ACTOR, previews, scenarios);
        admin = transactional(new ProjectRobotCatalogAdminService(projects, adminRepository, locks, reads, new ProjectRobotCatalogValidationService(reads)));
        jdbc.update("INSERT INTO edupilot_test.test_project(id, technical_key, name, application_type) VALUES (?, 'other-preview', 'Other', 'ANGULAR_SPRING')", OTHER);
    }
    @SuppressWarnings("unchecked") <T> T transactional(T target) {
        var factory = new ProxyFactory(target); factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return (T) factory.getProxy();
    }
    DraftScenarioCreationService service(ActorIdentity actor, RobotPlanPreviewRepository repository, RobotScenarioPersistenceRepository scenarioRepository) {
        return transactional(new DraftScenarioCreationService(() -> actor, permissions, validation, repository, scenarioRepository, codec));
    }
    @BeforeEach void validFixture() throws Exception {
        // Only the disposable container's seed is reset. No application datasource or files are used.
        jdbc.update("DELETE FROM edupilot_test.test_project_robot_resource_certification");
        jdbc.update("UPDATE edupilot_test.test_project SET configuration_version = 1, active = TRUE WHERE id = ?", PROJECT);
        jdbc.update("UPDATE edupilot_test.test_project_robot_profile SET catalog_configured = TRUE, resources_configured = TRUE, validated_configuration_version = 1, validated_at = clock_timestamp(), activated_at = clock_timestamp() WHERE project_id = ?", PROJECT);
        jdbc.update("UPDATE edupilot_test.robot_resource SET sha256 = ?, physical_verified_at = clock_timestamp()", "a".repeat(64));
        certify(Instant.now().minusSeconds(1), Instant.now().plusSeconds(899));
    }
    void certify(Instant verified, Instant expires) throws Exception {
        verified = verified.truncatedTo(ChronoUnit.MICROS); expires = expires.truncatedTo(ChronoUnit.MICROS);
        var view = reads.load(PROJECT); String nonce = UUID.randomUUID().toString();
        var unsigned = new RunnerCertification(PROJECT, view.configurationVersion(), verifier.hash(RobotCatalogManifestFactory.from(view)),
                "isolated-runner", "1", "sha256:" + "b".repeat(64), verified, expires, nonce,
                view.resources().stream().filter(r -> r.registryActive() && Boolean.TRUE.equals(r.associationActive()))
                        .map(r -> new RunnerCertification.Resource(r.relativePath(), r.sha256())).toList(),
                view.keywords().stream().filter(k -> k.active()).map(k -> new RunnerCertification.Keyword(k.name(), true,
                        k.arguments().stream().map(a -> a.name()).toList())).toList(), "isolated-key", null);
        var signer = Signature.getInstance("Ed25519"); signer.initSign(key.getPrivate()); signer.update(codec.encode(unsigned).getBytes(StandardCharsets.UTF_8));
        var signed = new RunnerCertification(unsigned.projectId(), unsigned.configurationVersion(), unsigned.manifestHash(), unsigned.runnerId(),
                unsigned.verifierVersion(), unsigned.imageDigest(), unsigned.verifiedAt(), unsigned.expiresAt(), unsigned.nonce(), unsigned.resources(),
                unsigned.keywords(), unsigned.keyId(), Base64.getEncoder().encodeToString(signer.sign()));
        certifications.insert(UUID.randomUUID(), PROJECT, view.configurationVersion(), signed.manifestHash(), signed.runnerId(), signed.verifierVersion(),
                signed.imageDigest(), signed.keyId(), signed.verifiedAt(), signed.expiresAt(), nonce, verifier.hash(signed), signed.signature(), codec.encode(signed));
    }
    TestSpecificationAnalysisService.AnalysisEvidence analysis() {
        var snapshot = catalogs.loadRequiredForGeneration(PROJECT);
        var understanding = new BusinessTestUnderstanding("Ouvrir les \u00e9l\u00e8ves", UNDERSTANDING.preconditions(), UNDERSTANDING.steps(),
                UNDERSTANDING.testData(), UNDERSTANDING.assertions(), UNDERSTANDING.ambiguities(), List.of(), UNDERSTANDING.assumptions(), List.of());
        var validated = new BusinessUnderstandingValidator().validate(understanding, REQUEST);
        var assembly = new DeterministicRobotPlanAssembler(new RobotCapabilityRegistry(), new RobotPlanValidator())
                .assemble(understanding, validated, new BusinessToRobotMappingService().map(understanding, snapshot), snapshot);
        assertThat(assembly.status()).isEqualTo(RobotPlanAssemblyStatus.ASSEMBLED);
        var response = new TestSpecificationResponse(PROJECT, snapshot.configurationVersion(), null, List.of(), List.of(), true,
                "COMPLETE", "MAPPED", List.of(), List.of(), false, 0, List.of(), 0, "MAPPED", List.of(), assembly);
        return new TestSpecificationAnalysisService.AnalysisEvidence(response, REQUEST, understanding, validated, snapshot);
    }
    UUID preview() { return store.store(PROJECT, analysis()).previewId(); }
    DraftScenarioCreationService.DraftReceipt create(UUID id) { return drafts.create(PROJECT, id, "Nom", "Description"); }
    StoredPreview read(UUID id) { return transaction.execute(status -> previews.lock(PROJECT, id).orElseThrow()); }
    int count(String table) { return jdbc.queryForObject("SELECT count(*) FROM edupilot_test." + table, Integer.class); }
    List<Integer> counts() { return List.of(count("test_robot_scenario"), count("test_robot_scenario_version"), count("test_robot_scenario_provenance")); }
    void rejected(UUID id, String code) {
        var before = counts();
        assertThatThrownBy(() -> create(id)).hasMessage(code);
        assertThat(counts()).isEqualTo(before); assertThat(read(id).consumedAt()).isNull();
    }
    void changeEvidence(UUID id, String path, String value, boolean rehash) throws Exception {
        var stored = read(id); var root = (ObjectNode) json.readTree(stored.evidence());
        if (path.startsWith("assembly.")) ((ObjectNode) root.get("assembly")).put(path.substring(9), value); else root.put(path, value);
        var evidence = codec.decode(root.toString(), PreviewEvidence.class);
        jdbc.update("UPDATE edupilot_test.test_robot_plan_preview SET evidence = CAST(? AS jsonb), integrity_hash = ? WHERE id = ?",
                codec.encode(evidence), rehash ? codec.hash(evidence) : stored.integrityHash(), id);
    }


    ScenarioPreparationRepository preparationRepository;
    DeterministicScenarioVerifier draftVerifier;
    ScenarioBusinessValidationService approvals;
    ScenarioSourcePreparationService sourcePreparation;
    @BeforeEach void preparationServices() {
        preparationRepository = new ScenarioPreparationRepository(jdbc);
        draftVerifier = new DeterministicScenarioVerifier(() -> ACTOR, permissions, preparationRepository, scenarios, validation, codec);
        approvals = transactional(new ScenarioBusinessValidationService(draftVerifier, preparationRepository, codec));
        sourcePreparation = transactional(new ScenarioSourcePreparationService(draftVerifier, preparationRepository, new RobotFileGenerator(new RobotPlanValidator()), certifications, codec));
    }
    record Workflow(DraftScenarioCreationService.DraftReceipt draft, Review review, BusinessValidation approval) { }
    Workflow ready(boolean approve) {
        var draft = create(preview()); var review = approvals.review(PROJECT, draft.scenarioId(), draft.versionId());
        var approval = approve ? approvals.validate(PROJECT, draft.scenarioId(), draft.versionId(), review.contentHash(), UUID.randomUUID().toString()) : null;
        return new Workflow(draft, review, approval);
    }
    SourcePreparation prepare(Workflow w) {
        return sourcePreparation.prepare(PROJECT, w.draft().scenarioId(), w.draft().versionId(), w.approval().id(), w.review().contentHash());
    }
    @Test void validApprovalAndPreparationRoundTripAreIdempotentAndStayDraft() {
        var w = ready(true); int before = count("test_project_robot_resource_certification");
        assertThat(approvals.validate(PROJECT, w.draft().scenarioId(), w.draft().versionId(), w.review().contentHash(), w.approval().idempotencyKey())).isEqualTo(w.approval());
        var result = prepare(w); assertThat(prepare(w)).isEqualTo(result);
        var version = scenarios.findVersionById(PROJECT, w.draft().versionId()).orElseThrow();
        assertThat(version.publicationStatus()).isEqualTo(RobotScenarioVersionPublicationStatus.DRAFT);
        assertThat(version.publishedSuiteReference()).isNull(); assertThat(version.publishedAt()).isNull();
        byte[] bytes = version.robotSource().getBytes(StandardCharsets.UTF_8);
        assertThat(bytes.length).isGreaterThan(version.robotSource().length());
        assertThat(version.robotSourceSha256()).isEqualTo(SourcePreparationHash(bytes));
        assertThat(result.sourceSha256()).isEqualTo(version.robotSourceSha256()); assertThat(result.sourceBytes()).isEqualTo(bytes.length);
        assertThat(result.actor().origin()).isEqualTo(ActorIdentity.Origin.SIMULATED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_source_preparation WHERE version_id = ?", Integer.class, version.id())).isEqualTo(1);
        assertThat(approvals.review(PROJECT, w.draft().scenarioId(), w.draft().versionId()).contentHash()).isEqualTo(w.review().contentHash());
        assertThat(count("test_project_robot_resource_certification")).isEqualTo(before);
    }
    String SourcePreparationHash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); } catch (Exception e) { throw new IllegalStateException(e); }
    }
    @Test void sourcePreparationWithoutApprovalIsRefused() {
        var w = ready(false);
        assertThatThrownBy(() -> sourcePreparation.prepare(PROJECT, w.draft().scenarioId(), w.draft().versionId(), UUID.randomUUID(), w.review().contentHash())).hasMessage("BUSINESS_VALIDATION_REQUIRED");
        assertThat(scenarios.findVersionById(PROJECT, w.draft().versionId()).orElseThrow().robotSource()).isNull();
    }
    @Test void staleBusinessMetadataInvalidatesReviewAndApproval() {
        var w = ready(true);
        jdbc.update("UPDATE edupilot_test.test_robot_scenario_version SET business_description = 'Changed' WHERE id = ?", w.draft().versionId());
        assertThatThrownBy(() -> approvals.validate(PROJECT, w.draft().scenarioId(), w.draft().versionId(), w.review().contentHash(), "stale-review")).hasMessage("SCENARIO_REVIEW_STALE");
        var current = approvals.review(PROJECT, w.draft().scenarioId(), w.draft().versionId());
        assertThatThrownBy(() -> sourcePreparation.prepare(PROJECT, w.draft().scenarioId(), w.draft().versionId(), w.approval().id(), current.contentHash())).hasMessage("BUSINESS_VALIDATION_STALE");
        assertThatThrownBy(() -> approvals.validate(PROJECT, w.draft().scenarioId(), w.draft().versionId(), current.contentHash(), w.approval().idempotencyKey()))
                .hasMessage("BUSINESS_VALIDATION_IDEMPOTENCY_CONFLICT");
        assertThat(scenarios.findVersionById(PROJECT, w.draft().versionId()).orElseThrow().robotSource()).isNull();
    }
    @Test void tamperedPlanAndProvenanceCannotBeApproved() {
        var w = ready(false);
        jdbc.update("UPDATE edupilot_test.test_robot_scenario_version SET robot_plan = jsonb_set(robot_plan, '{name}', '\"Changed\"'::jsonb) WHERE id = ?", w.draft().versionId());
        assertThatThrownBy(() -> approvals.validate(PROJECT, w.draft().scenarioId(), w.draft().versionId(), w.review().contentHash(), "tampered")).hasMessage("SCENARIO_PLAN_INTEGRITY_INVALID");
        var p = ready(false);
        jdbc.update("UPDATE edupilot_test.test_robot_scenario_provenance SET actor_id = ? WHERE version_id = ?", UUID.randomUUID(), p.draft().versionId());
        assertThatThrownBy(() -> approvals.validate(PROJECT, p.draft().scenarioId(), p.draft().versionId(), p.review().contentHash(), "tampered-provenance")).hasMessage("SCENARIO_PROVENANCE_INTEGRITY_INVALID");
    }
    @Test void expiredV4PreventsSourcePersistenceWithoutRenewal() throws Exception {
        var w = ready(true); jdbc.update("DELETE FROM edupilot_test.test_project_robot_resource_certification");
        certify(Instant.now().minusSeconds(1000), Instant.now().minusSeconds(100));
        int before = count("test_project_robot_resource_certification");
        assertThatThrownBy(() -> prepare(w)).isInstanceOf(ProjectRobotCatalogUnavailableException.class);
        assertThat(scenarios.findVersionById(PROJECT, w.draft().versionId()).orElseThrow().robotSource()).isNull();
        assertThat(count("test_project_robot_resource_certification")).isEqualTo(before);
    }
    @Test void sqlFailureRollsBackSourceAndPreparationMetadata() {
        var w = ready(true);
        var failing = new ScenarioPreparationRepository(jdbc) {
            @Override public void insertPreparation(SourcePreparation p, String integrity) { super.insertPreparation(p, integrity); super.insertPreparation(p, integrity); }
        };
        var service = transactional(new ScenarioSourcePreparationService(draftVerifier, failing, new RobotFileGenerator(new RobotPlanValidator()), certifications, codec));
        assertThatThrownBy(() -> service.prepare(PROJECT, w.draft().scenarioId(), w.draft().versionId(), w.approval().id(), w.review().contentHash())).isInstanceOf(DataAccessException.class);
        assertThat(scenarios.findVersionById(PROJECT, w.draft().versionId()).orElseThrow().robotSource()).isNull();
        assertThat(preparationRepository.preparation(PROJECT, w.draft().versionId())).isEmpty();
        assertThat(prepare(w)).isNotNull();
    }
    @Test void sqlAuditIsAppendOnly() {
        var w = ready(true); prepare(w);
        assertThatThrownBy(() -> jdbc.update("UPDATE edupilot_test.test_robot_business_validation SET content_hash = ? WHERE id = ?", "f".repeat(64), w.approval().id())).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM edupilot_test.test_robot_source_preparation WHERE version_id = ?", w.draft().versionId())).isInstanceOf(DataAccessException.class);
    }
    @Test void concurrentIdenticalApprovalReturnsOnePersistedValidation() throws Exception {
        var w = ready(false); String key = UUID.randomUUID().toString(); var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<BusinessValidation> call = () -> { start.await(); return approvals.validate(PROJECT, w.draft().scenarioId(), w.draft().versionId(), w.review().contentHash(), key); };
            var one = pool.submit(call); var two = pool.submit(call); start.countDown();
            assertThat(one.get(15, TimeUnit.SECONDS)).isEqualTo(two.get(15, TimeUnit.SECONDS));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_business_validation WHERE version_id = ?", Integer.class, w.draft().versionId())).isEqualTo(1);
    }
    @Test void concurrentIdenticalPreparationCreatesOneMetadataRow() throws Exception {
        var w = ready(true); var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<SourcePreparation> call = () -> { start.await(); return prepare(w); };
            var one = pool.submit(call); var two = pool.submit(call); start.countDown();
            assertThat(one.get(15, TimeUnit.SECONDS)).isEqualTo(two.get(15, TimeUnit.SECONDS));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_source_preparation WHERE version_id = ?", Integer.class, w.draft().versionId())).isEqualTo(1);
    }
    @Test void preparationIdempotencyIncludesActorAndValidationId() {
        var w = ready(true); prepare(w);
        var otherVerifier = new DeterministicScenarioVerifier(() -> new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.SIMULATED), permissions, preparationRepository, scenarios, validation, codec);
        var otherService = transactional(new ScenarioSourcePreparationService(otherVerifier, preparationRepository, new RobotFileGenerator(new RobotPlanValidator()), certifications, codec));
        assertThatThrownBy(() -> otherService.prepare(PROJECT, w.draft().scenarioId(), w.draft().versionId(), w.approval().id(), w.review().contentHash())).hasMessage("SOURCE_PREPARATION_IDEMPOTENCY_CONFLICT");
    }
    @Test void preparationDoesNotPublishImplicitly() {
        var w = ready(true); prepare(w);
        var stored = scenarios.findVersionById(PROJECT, w.draft().versionId()).orElseThrow();
        assertThat(stored.publicationStatus()).isEqualTo(RobotScenarioVersionPublicationStatus.DRAFT);
        assertThat(stored.publishedSuiteReference()).isNull(); assertThat(stored.publishedAt()).isNull();
    }
    @Test void legacyDraftAndOtherProjectCannotEnterDeterministicWorkflow() {
        var historical = scenarios.createScenario(UUID.randomUUID(), PROJECT, "Legacy", null);
        var v = scenarios.createVersion(UUID.randomUUID(), historical.id(), PROJECT, 1, "Legacy", "{}", "source", "a".repeat(64), 1);
        assertThatThrownBy(() -> approvals.review(PROJECT, historical.id(), v.id())).hasMessage("DETERMINISTIC_PROVENANCE_REQUIRED");
        var w = ready(false);
        assertThatThrownBy(() -> approvals.review(OTHER, w.draft().scenarioId(), w.draft().versionId())).hasMessage("SCENARIO_NOT_FOUND");
    }
    @Test void storedSourceTamperingIsDetectedOnRetry() {
        var w = ready(true); prepare(w);
        jdbc.update("UPDATE edupilot_test.test_robot_scenario_version SET robot_source = robot_source || 'changed' WHERE id = ?", w.draft().versionId());
        assertThatThrownBy(() -> prepare(w)).hasMessage("SCENARIO_SOURCE_INTEGRITY_INVALID");
    }
    @Test void sqlFailureRollsBackBusinessValidation() {
        var w = ready(false);
        var failing = new ScenarioPreparationRepository(jdbc) {
            @Override public void insertValidation(BusinessValidation v, String integrity) { super.insertValidation(v, integrity); super.insertValidation(v, integrity); }
        };
        var service = transactional(new ScenarioBusinessValidationService(draftVerifier, failing, codec));
        int before = count("test_robot_business_validation");
        assertThatThrownBy(() -> service.validate(PROJECT, w.draft().scenarioId(), w.draft().versionId(), w.review().contentHash(), "failure"))
                .isInstanceOf(DataAccessException.class);
        assertThat(count("test_robot_business_validation")).isEqualTo(before);
    }
    @Test void newRestEndpointsRequireAdminAndRejectClientAuthority() throws Exception {
        var w = ready(false);
        var mvc = MockMvcBuilders.standaloneSetup(new ScenarioPreparationController(approvals, sourcePreparation))
                .setControllerAdvice(new ScenarioPreparationExceptionHandler()).addFilters(new AdminMutationFilter("isolated-token")).build();
        String url = "/api/test-projects/" + PROJECT + "/scenarios/" + w.draft().scenarioId() + "/versions/" + w.draft().versionId();
        String body = codec.encode(Map.of("expectedContentHash", w.review().contentHash(), "idempotencyKey", "rest-approval"));
        mvc.perform(get(url + "/business-validation/content")).andExpect(status().isOk()).andExpect(jsonPath("$.contentHash").value(w.review().contentHash()));
        mvc.perform(post(url + "/business-validation").contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post(url + "/business-validation").header(AdminMutationFilter.HEADER, "isolated-token").header("X-Actor-Id", UUID.randomUUID())
                .contentType("application/json").content(body)).andExpect(status().isBadRequest());
        mvc.perform(post(url + "/business-validation").header(AdminMutationFilter.HEADER, "isolated-token").contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.actor.origin").value("SIMULATED"));
        var approval = preparationRepository.validationByKey(PROJECT, ACTOR, "rest-approval").orElseThrow().validation();
        String sourceBody = codec.encode(Map.of("expectedContentHash", w.review().contentHash(), "validationId", approval.id()));
        mvc.perform(post(url + "/robot-source").header(AdminMutationFilter.HEADER, "isolated-token").contentType("application/json").content(sourceBody))
                .andExpect(status().isOk()).andExpect(jsonPath("$.generatorVersion").value(ScenarioSourcePreparationService.GENERATOR_VERSION));
        var extra = new LinkedHashMap<String,Object>(Map.of("expectedContentHash", w.review().contentHash(), "validationId", approval.id())); extra.put("robotPlan", Map.of());
        mvc.perform(post(url + "/robot-source").header(AdminMutationFilter.HEADER, "isolated-token").contentType("application/json").content(codec.encode(extra)))
                .andExpect(status().isBadRequest());
    }
}
