package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.robot.scenario.publication.*;
import com.scholarmba.ai.robot.scenario.execution.ScenarioExecutionAdmissionService;
import com.scholarmba.ai.robot.execution.config.RobotRunnerProperties;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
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
@EnabledIfSystemProperty(named = "edupilot.phase636b", matches = "true")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ScenarioPublicationPostgresIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("publication_isolated").withUsername("preview_test").withPassword("preview_test");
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
    CertificationProperties certificationProperties;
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
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("publication_isolated");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.flyway_schema_history WHERE success AND version IS NOT NULL", Integer.class)).isEqualTo(11);
        System.out.println("PHASE636B PostgreSQL=" + jdbc.queryForObject("SHOW server_version", String.class)
                + " container=" + POSTGRES.getContainerId() + " image=" + POSTGRES.getDockerImageName());
        manager = new DataSourceTransactionManager(source); transaction = new TransactionTemplate(manager);
        projects = new TestProjectRepository(jdbc); scenarios = new RobotScenarioPersistenceRepository(jdbc);
        previews = new RobotPlanPreviewRepository(jdbc); locks = new RobotCatalogAdminWriteRepository(jdbc);
        var adminRepository = new RobotCatalogAdminRepository(jdbc);
        reads = new ProjectRobotCatalogAdminReadService(projects, adminRepository, new RobotResourceRegistryRepository(jdbc));
        key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        certificationProperties = new CertificationProperties(); certificationProperties.setRunnerId("isolated-runner");
        certificationProperties.setImageDigest("sha256:" + "b".repeat(64)); certificationProperties.setKeyId("isolated-key");
        certificationProperties.setPublicKey(Base64.getEncoder().encodeToString(key.getPublic().getEncoded()));
        verifier = new CertificationVerifier(certificationProperties, json); certifications = new CertificationRepository(jdbc);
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

    @TempDir Path storage;
    ScenarioPublicationRepository operations;
    RobotSuitePublisher publisher;
    ScenarioPublicationService publication;
    @BeforeEach void publicationServices() {
        operations = new ScenarioPublicationRepository(jdbc, codec);
        publisher = physicalPublisher();
        publication = publishing(draftVerifier, operations, publisher, scenarios);
    }
    RobotRunnerProperties properties() {
        var properties = new RobotRunnerProperties(); properties.setTestsDirectory(storage); return properties;
    }
    RobotSuitePublisher physicalPublisher() { return new RobotSuitePublisher(properties()); }
    ScenarioPublicationService publishing(DeterministicScenarioVerifier check, ScenarioPublicationRepository ops,
            RobotSuitePublisher physical, RobotScenarioPersistenceRepository repository) {
        return new ScenarioPublicationService(check, preparationRepository, ops, repository,
                new RobotFileGenerator(new RobotPlanValidator()), physical, codec, manager);
    }
    Workflow prepared() { var w = ready(true); prepare(w); return w; }
    StoredRobotScenarioVersion publish(Workflow w) { return publication.publish(PROJECT, w.draft().scenarioId(), w.draft().versionId()); }
    PublicationContracts.Operation operation(Workflow w) { return operations.find(PROJECT, w.draft().versionId()).orElseThrow(); }
    String file(Workflow w) { return "scenario-" + w.draft().versionId().toString().replace("-", "") + ".robot"; }
    void draft(Workflow w) {
        var v = scenarios.findVersionById(PROJECT, w.draft().versionId()).orElseThrow();
        assertThat(v.publicationStatus()).isEqualTo(RobotScenarioVersionPublicationStatus.DRAFT);
        assertThat(v.publishedAt()).isNull(); assertThat(v.publishedSuiteReference()).isNull();
    }
    RobotSuitePublisher failing(boolean afterWrite) {
        return new RobotSuitePublisher(properties()) {
            @Override public PublishedRobotSuite publishStable(GeneratedRobotScenario generated) {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                if (afterWrite) super.publishStable(generated);
                throw new com.scholarmba.ai.robot.exception.RobotSuitePublicationException("simulated crash");
            }
        };
    }
    @Test void explicitHistoricalPostPublishesExactlyAndRepeatsTheSameResult() throws Exception {
        var w = prepared(); int certificationsBefore = count("test_project_robot_resource_certification");
        int executionsBefore = count("test_robot_execution");
        var management = new RobotScenarioManagementService(scenarios, projects, catalogs, null, null, null, json);
        management.setDeterministicPublication(publication);
        var result = management.publish(PROJECT, w.draft().scenarioId(), w.draft().versionId());
        assertThat(result.publicationStatus()).isEqualTo(RobotScenarioVersionPublicationStatus.PUBLISHED);
        assertThat(result.publishedSuiteReference()).isEqualTo(file(w));
        assertThat(Files.readAllBytes(storage.resolve(file(w)))).isEqualTo(result.robotSource().getBytes(StandardCharsets.UTF_8));
        assertThat(management.publish(PROJECT, w.draft().scenarioId(), w.draft().versionId())).isEqualTo(result);
        assertThat(operation(w).state()).isEqualTo(PublicationContracts.State.PUBLISHED);
        assertThat(operation(w).publishedAt()).isEqualTo(result.publishedAt());
        assertThat(scenarios.isPublishedDeterministicSuiteReference(PROJECT, result.publishedSuiteReference())).isTrue();
        assertThat(scenarios.isPublishedDeterministicSuiteReference(OTHER, result.publishedSuiteReference())).isFalse();
        assertThat(count("test_project_robot_resource_certification")).isEqualTo(certificationsBefore);
        assertThat(count("test_robot_execution")).isEqualTo(executionsBefore);
        assertThatThrownBy(() -> jdbc.update("UPDATE edupilot_test.test_robot_scenario_version SET business_description = 'changed' WHERE id = ?", result.id()))
                .isInstanceOf(DataAccessException.class);
    }
    @Test void preparationAloneDoesNotReserveOrWrite() {
        var w = prepared(); draft(w);
        assertThat(operations.find(PROJECT, w.draft().versionId())).isEmpty();
        assertThat(storage).isEmptyDirectory();
    }
    @Test void deterministicExecutionAdmissionRevalidatesPublishedV11ArtifactAndCurrentV4() throws Exception {
        var w = prepared(); var published = publish(w);
        var gate = transactional(new ScenarioExecutionAdmissionService(draftVerifier, preparationRepository,
                operations, publisher, codec, certificationProperties, certifications));

        var admitted = gate.admit(PROJECT, w.draft().scenarioId(), w.draft().versionId());
        assertThat(admitted.suiteReference()).isEqualTo(published.publishedSuiteReference());
        assertThat(admitted.suiteSha256()).isEqualTo(published.robotSourceSha256());
        assertThat(admitted.suiteBytes()).isEqualTo(published.robotSource().getBytes(StandardCharsets.UTF_8).length);
        assertThat(admitted.resources()).isNotEmpty().allMatch(resource -> resource.sha256().matches("[0-9a-f]{64}"));

        Files.writeString(storage.resolve(published.publishedSuiteReference()), "substituted");
        assertThatThrownBy(() -> gate.admit(PROJECT, w.draft().scenarioId(), w.draft().versionId()))
                .hasMessage("SCENARIO_PUBLISHED_SOURCE_MISSING");
    }
    @Test void deterministicExecutionAdmissionRejectsUnpublishedArchivedAndExpiredCertification() throws Exception {
        var unpublished = prepared();
        var gate = transactional(new ScenarioExecutionAdmissionService(draftVerifier, preparationRepository,
                operations, publisher, codec, certificationProperties, certifications));
        assertThatThrownBy(() -> gate.admit(PROJECT, unpublished.draft().scenarioId(), unpublished.draft().versionId()))
                .hasMessage("SCENARIO_VERSION_NOT_PUBLISHED");

        var archived = prepared(); publish(archived);
        scenarios.archiveScenario(PROJECT, archived.draft().scenarioId());
        assertThatThrownBy(() -> gate.admit(PROJECT, archived.draft().scenarioId(), archived.draft().versionId()))
                .hasMessage("SCENARIO_ARCHIVED");

        var expired = prepared(); publish(expired);
        jdbc.update("UPDATE edupilot_test.test_project_robot_resource_certification SET expires_at = clock_timestamp() - INTERVAL '1 second' WHERE project_id = ?", PROJECT);
        assertThatThrownBy(() -> gate.admit(PROJECT, expired.draft().scenarioId(), expired.draft().versionId()))
                .isInstanceOf(ProjectRobotCatalogUnavailableException.class);
    }
    @Test void noPreparationIsRefusedBeforeReservation() {
        var w = ready(true);
        assertThatThrownBy(() -> publish(w)).hasMessage("SOURCE_PREPARATION_REQUIRED");
        assertThat(operations.find(PROJECT, w.draft().versionId())).isEmpty();
    }

    @Test void executionAdmissionRejectsWrongProjectDeniedPermissionAndChangedV4Resources() throws Exception {
        var w = prepared(); publish(w);
        var gate = transactional(new ScenarioExecutionAdmissionService(draftVerifier, preparationRepository,
                operations, publisher, codec, certificationProperties, certifications));
        assertThatThrownBy(() -> gate.admit(OTHER, w.draft().scenarioId(), w.draft().versionId()))
                .isInstanceOf(PreviewException.class);
        var denied = new DeterministicScenarioVerifier(() -> ACTOR, (a,p,right) -> {
            if (right == ProjectAuthorizationService.Permission.EXECUTE_SCENARIO)
                throw new PreviewException(403, "PROJECT_PERMISSION_DENIED");
        }, preparationRepository, scenarios, validation, codec);
        var deniedGate = transactional(new ScenarioExecutionAdmissionService(denied, preparationRepository,
                operations, publisher, codec, certificationProperties, certifications));
        assertThatThrownBy(() -> deniedGate.admit(PROJECT, w.draft().scenarioId(), w.draft().versionId()))
                .hasMessage("PROJECT_PERMISSION_DENIED");
        jdbc.update("UPDATE edupilot_test.robot_resource SET sha256 = ?", "c".repeat(64));
        assertThatThrownBy(() -> gate.admit(PROJECT, w.draft().scenarioId(), w.draft().versionId()))
                .isInstanceOf(ProjectRobotCatalogUnavailableException.class);
    }
    @Test void missingPermissionCannotReserveEvenAfterPublication() {
        var w = prepared();
        var denied = new DeterministicScenarioVerifier(() -> ACTOR, (a,p,right) -> {
            if (right == ProjectAuthorizationService.Permission.PUBLISH_SCENARIO) throw new PreviewException(403, "PROJECT_PERMISSION_DENIED");
        }, preparationRepository, scenarios, validation, codec);
        var service = publishing(denied, operations, publisher, scenarios);
        assertThatThrownBy(() -> service.publish(PROJECT, w.draft().scenarioId(), w.draft().versionId())).hasMessage("PROJECT_PERMISSION_DENIED");
        assertThat(operations.find(PROJECT, w.draft().versionId())).isEmpty();
        publish(w);
        assertThatThrownBy(() -> service.publish(PROJECT, w.draft().scenarioId(), w.draft().versionId())).hasMessage("PROJECT_PERMISSION_DENIED");
    }
    @Test void reservationRollbackLeavesNoIntentOrFile() {
        var w = prepared();
        var fail = new ScenarioPublicationRepository(jdbc, codec) {
            @Override public PublicationContracts.Operation insert(PublicationContracts.Reservation r) {
                super.insert(r); throw new IllegalStateException("reservation rollback");
            }
        };
        assertThatThrownBy(() -> publishing(draftVerifier, fail, publisher, scenarios).publish(PROJECT, w.draft().scenarioId(), w.draft().versionId()))
                .hasMessage("reservation rollback");
        assertThat(operations.find(PROJECT, w.draft().versionId())).isEmpty(); assertThat(storage).isEmptyDirectory(); draft(w);
        publish(w);
    }
    @ParameterizedTest @ValueSource(booleans = {false, true})
    void crashBeforeOrAfterPhysicalWriteResumesTheSameReservation(boolean afterWrite) {
        var w = prepared();
        assertThatThrownBy(() -> publishing(draftVerifier, operations, failing(afterWrite), scenarios).publish(PROJECT, w.draft().scenarioId(), w.draft().versionId()))
                .hasMessage("PUBLICATION_RECOVERABLE");
        var reserved = operation(w); assertThat(reserved.state()).isEqualTo(PublicationContracts.State.RESERVED); draft(w);
        assertThat(Files.exists(storage.resolve(file(w)))).isEqualTo(afterWrite);
        var result = publish(w);
        assertThat(operation(w).reservation()).isEqualTo(reserved.reservation());
        assertThat(result.publicationStatus()).isEqualTo(RobotScenarioVersionPublicationStatus.PUBLISHED);
    }
    @Test void readinessCommitFailureKeepsWrittenArtifactAndResumes() {
        var w = prepared();
        var fail = new ScenarioPublicationRepository(jdbc, codec) {
            @Override public void artifactReady(UUID id) { super.artifactReady(id); throw new IllegalStateException("readiness rollback"); }
        };
        assertThatThrownBy(() -> publishing(draftVerifier, fail, publisher, scenarios).publish(PROJECT, w.draft().scenarioId(), w.draft().versionId())).hasMessage("readiness rollback");
        assertThat(operation(w).state()).isEqualTo(PublicationContracts.State.RESERVED); draft(w);
        assertThat(storage.resolve(file(w))).exists(); publish(w);
    }
    @Test void finalizationFailureRollsBackBothRowsAndResumes() {
        var w = prepared();
        var fail = new RobotScenarioPersistenceRepository(jdbc) {
            @Override public Optional<StoredRobotScenarioVersion> markPublished(UUID p, UUID v, String file, Instant at) {
                super.markPublished(p, v, file, at); throw new IllegalStateException("finalization rollback");
            }
        };
        assertThatThrownBy(() -> publishing(draftVerifier, operations, publisher, fail).publish(PROJECT, w.draft().scenarioId(), w.draft().versionId()))
                .hasMessage("finalization rollback");
        assertThat(operation(w).state()).isEqualTo(PublicationContracts.State.ARTIFACT_READY); draft(w);
        assertThat(storage.resolve(file(w))).exists(); publish(w);
    }
    @Test void lostHttpResponseReturnsCommittedResultEvenAfterV4Expiry() throws Exception {
        var w = prepared(); var committed = publish(w); var before = operation(w);
        jdbc.update("DELETE FROM edupilot_test.test_project_robot_resource_certification");
        certify(Instant.now().minusSeconds(1200), Instant.now().minusSeconds(300));
        assertThat(publish(w)).isEqualTo(committed); assertThat(operation(w)).isEqualTo(before);
    }
    @Test void existingDifferentBytesCauseExplicitConflictWithoutOverwrite() throws Exception {
        var w = prepared(); Files.writeString(storage.resolve(file(w)), "collision");
        assertThatThrownBy(() -> publish(w)).hasMessage("PUBLICATION_ARTIFACT_CONFLICT");
        assertThat(Files.readString(storage.resolve(file(w)))).isEqualTo("collision");
        assertThat(operation(w).state()).isEqualTo(PublicationContracts.State.RESERVED); draft(w);
    }
    @Test void repeatedReservationWithDifferentActorConflicts() {
        var w = prepared();
        assertThatThrownBy(() -> publishing(draftVerifier, operations, failing(false), scenarios).publish(PROJECT, w.draft().scenarioId(), w.draft().versionId())).hasMessage("PUBLICATION_RECOVERABLE");
        var other = new DeterministicScenarioVerifier(() -> new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.SIMULATED), permissions,
                preparationRepository, scenarios, validation, codec);
        assertThatThrownBy(() -> publishing(other, operations, publisher, scenarios).publish(PROJECT, w.draft().scenarioId(), w.draft().versionId()))
                .hasMessage("PUBLICATION_IDEMPOTENCY_CONFLICT");
        publish(w);
        assertThatThrownBy(() -> publishing(other, operations, publisher, scenarios).publish(PROJECT, w.draft().scenarioId(), w.draft().versionId()))
                .hasMessage("PUBLICATION_IDEMPOTENCY_CONFLICT");
    }
    @Test void twoApplicationInstancesConvergeOnOneOperationAndFile() throws Exception {
        var w = prepared(); var start = new CountDownLatch(1);
        var second = publishing(draftVerifier, new ScenarioPublicationRepository(jdbc, codec), physicalPublisher(), scenarios);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var results = new ArrayList<Future<StoredRobotScenarioVersion>>();
            for (int i = 0; i < 4; i++) { var svc = i % 2 == 0 ? publication : second;
                results.add(pool.submit(() -> { start.await(); return svc.publish(PROJECT, w.draft().scenarioId(), w.draft().versionId()); })); }
            start.countDown(); var first = results.getFirst().get(30, TimeUnit.SECONDS);
            for (var result : results) assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo(first);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_publication_operation WHERE version_id = ?", Integer.class, w.draft().versionId())).isEqualTo(1);
        try (var files = Files.list(storage)) { assertThat(files.filter(p -> p.toString().endsWith(".robot")).count()).isEqualTo(1); }
    }
    @ParameterizedTest @ValueSource(booleans = {false, true})
    void expiredOrInvalidV4RefusesFreshPublicationAndRecovery(boolean resume) throws Exception {
        var w = prepared();
        if (resume) assertThatThrownBy(() -> publishing(draftVerifier, operations, failing(true), scenarios).publish(PROJECT, w.draft().scenarioId(), w.draft().versionId())).hasMessage("PUBLICATION_RECOVERABLE");
        jdbc.update("DELETE FROM edupilot_test.test_project_robot_resource_certification");
        certify(Instant.now().minusSeconds(1200), Instant.now().minusSeconds(300));
        assertThatThrownBy(() -> publish(w)).isInstanceOf(ProjectRobotCatalogUnavailableException.class); draft(w);
        jdbc.update("DELETE FROM edupilot_test.test_project_robot_resource_certification");
        certify(Instant.now().minusSeconds(1), Instant.now().plusSeconds(899));
        jdbc.update("UPDATE edupilot_test.test_project_robot_resource_certification SET attestation_hash = ? WHERE project_id = ?", "f".repeat(64), PROJECT);
        assertThatThrownBy(() -> publish(w)).isInstanceOf(ProjectRobotCatalogUnavailableException.class); draft(w);
    }
    @Test void staleBusinessValidationRefusesPublication() {
        var w = prepared(); jdbc.update("UPDATE edupilot_test.test_robot_scenario_version SET business_description = 'changed' WHERE id = ?", w.draft().versionId());
        assertThatThrownBy(() -> publish(w)).hasMessage("BUSINESS_VALIDATION_STALE"); draft(w);
    }
    @ParameterizedTest @ValueSource(strings = {"registryVersion", "mappingRulesetVersion"})
    void obsoleteRegistryOrRulesetCannotBePublishedEvenWithCoherentHashes(String field) throws Exception {
        var w = prepared(); var id = w.draft().versionId();
        var provenance = transaction.execute(s -> preparationRepository.provenance(PROJECT, id).orElseThrow());
        var node = (ObjectNode) json.readTree(provenance.evidenceJson());
        ((ObjectNode) node.get("assembly")).put(field, "obsolete");
        var evidence = codec.decode(node.toString(), PreviewEvidence.class); String hash = codec.hash(evidence);
        jdbc.update("UPDATE edupilot_test.test_robot_scenario_provenance SET evidence = CAST(? AS jsonb), integrity_hash = ? WHERE version_id = ?", codec.encode(evidence), hash, id);
        jdbc.update("UPDATE edupilot_test.test_robot_plan_preview SET evidence = CAST(? AS jsonb), integrity_hash = ? WHERE id = ?", codec.encode(evidence), hash, provenance.previewId());
        assertThatThrownBy(() -> publish(w)).hasMessage("PREVIEW_VERSION_MISMATCH"); draft(w);
    }
    @Test void changedCatalogueRefusesPublicationAndDoesNotRenewCertification() {
        var w = prepared(); int before = count("test_project_robot_resource_certification");
        jdbc.update("UPDATE edupilot_test.test_project SET configuration_version = configuration_version + 1 WHERE id = ?", PROJECT);
        assertThatThrownBy(() -> publish(w)).isInstanceOf(ProjectRobotCatalogUnavailableException.class); draft(w);
        assertThat(count("test_project_robot_resource_certification")).isEqualTo(before);
    }
    @Test void alteredProvenanceRefusesPublication() {
        var w = prepared();
        jdbc.update("UPDATE edupilot_test.test_robot_scenario_provenance SET integrity_hash = ? WHERE version_id = ?", "f".repeat(64), w.draft().versionId());
        assertThatThrownBy(() -> publish(w)).hasMessage("SCENARIO_PROVENANCE_INTEGRITY_INVALID"); draft(w);
    }
    @ParameterizedTest @ValueSource(strings = {"robot_source", "robot_source_sha256", "robot_plan"})
    void alteredSourceHashOrPlanRefusesPublication(String column) {
        var w = prepared();
        switch (column) {
            case "robot_source" -> jdbc.update("UPDATE edupilot_test.test_robot_scenario_version SET robot_source = robot_source || 'altered' WHERE id = ?", w.draft().versionId());
            case "robot_source_sha256" -> jdbc.update("UPDATE edupilot_test.test_robot_scenario_version SET robot_source_sha256 = ? WHERE id = ?", "b".repeat(64), w.draft().versionId());
            default -> jdbc.update("UPDATE edupilot_test.test_robot_scenario_version SET robot_plan = '{}'::jsonb WHERE id = ?", w.draft().versionId());
        }
        assertThatThrownBy(() -> publish(w)).isInstanceOf(RuntimeException.class); draft(w);
        assertThat(operations.find(PROJECT, w.draft().versionId())).isEmpty();
    }
    @Test void immutablePreparationAndOperationAuditCannotBeRewritten() {
        var w = prepared();
        assertThatThrownBy(() -> jdbc.update("UPDATE edupilot_test.test_robot_source_preparation SET source_bytes = 1 WHERE version_id = ?", w.draft().versionId())).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> publishing(draftVerifier, operations, failing(false), scenarios).publish(PROJECT, w.draft().scenarioId(), w.draft().versionId())).hasMessage("PUBLICATION_RECOVERABLE");
        assertThatThrownBy(() -> jdbc.update("UPDATE edupilot_test.test_robot_publication_operation SET reservation = '{}'::jsonb WHERE version_id = ?", w.draft().versionId())).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM edupilot_test.test_robot_publication_operation WHERE version_id = ?", w.draft().versionId())).isInstanceOf(DataAccessException.class);
    }
    @Test void writtenFileIsNeverPublishedIfArchivalWinsDuringIo() throws Exception {
        var w = prepared(); var written = new CountDownLatch(1); var archived = new CountDownLatch(1);
        var blocking = new RobotSuitePublisher(properties()) {
            @Override public PublishedRobotSuite publishStable(GeneratedRobotScenario generated) {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                var result = super.publishStable(generated); written.countDown();
                try { assertThat(archived.await(15, TimeUnit.SECONDS)).isTrue(); } catch (InterruptedException e) { throw new RuntimeException(e); }
                return result;
            }
        };
        try (var pool = Executors.newSingleThreadExecutor()) {
            var future = pool.submit(() -> publishing(draftVerifier, operations, blocking, scenarios).publish(PROJECT, w.draft().scenarioId(), w.draft().versionId()));
            assertThat(written.await(15, TimeUnit.SECONDS)).isTrue();
            transaction.executeWithoutResult(s -> scenarios.archiveScenario(PROJECT, w.draft().scenarioId())); archived.countDown();
            assertThatThrownBy(() -> future.get(15, TimeUnit.SECONDS)).hasCauseInstanceOf(PreviewException.class).hasRootCauseMessage("SCENARIO_ARCHIVED");
        }
        draft(w); assertThat(storage.resolve(file(w))).exists();
        assertThat(operation(w).state()).isEqualTo(PublicationContracts.State.RESERVED);
    }
    @Test void databaseRejectsPublishedVersionWithoutCompletedOperation() {
        var w = prepared();
        assertThatThrownBy(() -> scenarios.markPublished(PROJECT, w.draft().versionId(), file(w), Instant.now())).isInstanceOf(DataAccessException.class); draft(w);
    }
    @Test void historicalDraftRetainsOriginalPublisherAndNoProvenanceIsInvented() {
        var files = new RobotFileGenerator(new RobotPlanValidator());
        var management = new RobotScenarioManagementService(scenarios, projects, catalogs, new RobotPlanParser(json), files, publisher, json);
        management.setDeterministicPublication(publication);
        var scenario = management.create(PROJECT, "Legacy", "Description", codec.encode(analysis().response().robotPlanAssembly().plan()));
        var version = scenarios.listVersions(PROJECT, scenario.id()).getFirst();
        var result = management.publish(PROJECT, scenario.id(), version.id());
        assertThat(result.publicationStatus()).isEqualTo(RobotScenarioVersionPublicationStatus.PUBLISHED);
        assertThat(management.publish(PROJECT, scenario.id(), version.id())).isEqualTo(result);
        assertThat(scenarios.hasDeterministicProvenance(PROJECT, version.id())).isFalse();
        assertThat(operations.find(PROJECT, version.id())).isEmpty();
    }
    @Test void explicitRestPublicationAndInspectionRejectClientAuthority() throws Exception {
        var w = prepared();
        var management = new RobotScenarioManagementService(scenarios, projects, catalogs, null, null, null, json);
        management.setDeterministicPublication(publication);
        var mvc = MockMvcBuilders.standaloneSetup(new RobotScenarioManagementController(management), new ScenarioPublicationController(publication))
                .setControllerAdvice(new RobotScenarioManagementExceptionHandler(), new ScenarioPreparationExceptionHandler())
                .addFilters(new AdminMutationFilter("isolated-token")).build();
        String url = "/api/test-projects/" + PROJECT + "/scenarios/" + w.draft().scenarioId() + "/versions/" + w.draft().versionId();
        mvc.perform(post(url + "/publish")).andExpect(status().isUnauthorized());
        mvc.perform(post(url + "/publish").header(AdminMutationFilter.HEADER, "isolated-token").header("X-Actor-Id", UUID.randomUUID())).andExpect(status().isBadRequest());
        mvc.perform(post(url + "/publish").header(AdminMutationFilter.HEADER, "isolated-token").contentType("application/json").content("{\"robotSource\":\"fake\"}")).andExpect(status().isBadRequest());
        mvc.perform(post(url + "/publish").header(AdminMutationFilter.HEADER, "isolated-token")).andExpect(status().isOk()).andExpect(jsonPath("$.publicationStatus").value("PUBLISHED"));
        mvc.perform(get(url + "/publication-operation")).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("PUBLISHED"));
    }
}
