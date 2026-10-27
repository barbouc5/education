package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scholarmba.ai.ollama.OllamaClient;
import com.scholarmba.ai.project.repository.TestProjectRepository;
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
import com.scholarmba.ai.robot.scenario.preparation.*;
import com.scholarmba.ai.robot.scenario.publication.*;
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
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real PostgreSQL, V4 Ed25519 verification and transactions. Only AI is mocked in HTTP contract tests. */
@EnabledIfSystemProperty(named = "edupilot.phase635b", matches = "true")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CertifiedPreviewPostgresIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("certified_preview_isolated").withUsername("preview_test").withPassword("preview_test");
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
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(11);
        jdbc = new JdbcTemplate(source);
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("certified_preview_isolated");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.flyway_schema_history WHERE success AND version IS NOT NULL", Integer.class)).isEqualTo(11);
        System.out.println("PHASE635B PostgreSQL=" + jdbc.queryForObject("SHOW server_version", String.class)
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
        var validated = new BusinessUnderstandingValidator().validate(UNDERSTANDING, REQUEST);
        var assembly = new DeterministicRobotPlanAssembler(new RobotCapabilityRegistry(), new RobotPlanValidator())
                .assemble(UNDERSTANDING, validated, new BusinessToRobotMappingService().map(UNDERSTANDING, snapshot), snapshot);
        assertThat(assembly.status()).isEqualTo(RobotPlanAssemblyStatus.ASSEMBLED);
        var response = new TestSpecificationResponse(PROJECT, snapshot.configurationVersion(), null, List.of(), List.of(), true,
                "COMPLETE", "MAPPED", List.of(), List.of(), false, 0, List.of(), 0, "MAPPED", List.of(), assembly);
        return new TestSpecificationAnalysisService.AnalysisEvidence(response, REQUEST, UNDERSTANDING, validated, snapshot);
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

    @Test void roundTripUsesValueBasedProvenanceAndRealCryptographicRevalidation() {
        var a = analysis(); var receipt = store.store(PROJECT, a); var stored = read(receipt.previewId());
        var loaded = codec.decode(stored.evidence(), PreviewEvidence.class);
        assertThat(receipt.analysis()).isEqualTo(RobotPlanPreviewAnalysis.from(a));
        assertThat(receipt.analysis().understanding()).isEqualTo(loaded.understanding());
        assertThat(receipt.analysis().understandingStatus()).isEqualTo(loaded.validation().status());
        assertThat(loaded.assembly()).isEqualTo(a.response().robotPlanAssembly()).isNotSameAs(a.response().robotPlanAssembly());
        assertThat(catalogs.loadRequiredForGeneration(PROJECT)).isEqualTo(a.catalog()).isNotSameAs(a.catalog());
        var result = create(receipt.previewId());
        var version = scenarios.findVersionById(PROJECT, result.versionId()).orElseThrow();
        assertThat(version.robotSource()).isNull(); assertThat(version.robotSourceSha256()).isNull();
        assertThat(version.publicationStatus()).isEqualTo(RobotScenarioVersionPublicationStatus.DRAFT);
        assertThat(scenarios.findScenario(PROJECT, result.scenarioId()).orElseThrow().status()).isEqualTo(RobotScenarioStatus.ACTIVE);
        assertThat(jdbc.queryForObject("SELECT actor_origin FROM edupilot_test.test_robot_scenario_provenance WHERE version_id = ?", String.class, result.versionId())).isEqualTo("SIMULATED");
        assertThat(jdbc.queryForObject("SELECT evidence FROM edupilot_test.test_robot_scenario_provenance WHERE version_id = ?", String.class, result.versionId()))
                .isEqualTo(stored.evidence());
        assertThat(create(receipt.previewId())).isEqualTo(result);
        assertThat(read(receipt.previewId()).consumedAt()).isNotNull();
    }

    TestSpecificationAnalysisService pipeline(OllamaClient ai) {
        return new TestSpecificationAnalysisService(ai, json, catalogs, new TestSpecificationPromptBuilder(json),
                new BusinessUnderstandingPromptBuilder(json), new BusinessUnderstandingValidator(), new BusinessToRobotMappingService(),
                new DeterministicRobotPlanAssembler(new RobotCapabilityRegistry(), new RobotPlanValidator()), null, false, 6);
    }

    @Test void enrichedHttpPreviewAndIdempotentDraftSharePersistedEvidenceWithOneAiCall() throws Exception {
        var ai = mock(OllamaClient.class);
        when(ai.generateJson(anyString())).thenReturn(json.writeValueAsString(UNDERSTANDING));
        var mvc = MockMvcBuilders.standaloneSetup(new RobotPlanPreviewController(store, drafts, pipeline(ai)))
                .setMessageConverters(new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(json))
                .setControllerAdvice(new RobotPlanPreviewExceptionHandler()).addFilters(new AdminMutationFilter("test-token")).build();
        var response = mvc.perform(post("/api/test-projects/" + PROJECT + "/test-specifications/previews")
                        .header(AdminMutationFilter.HEADER, "test-token").contentType("application/json")
                        .content(json.writeValueAsString(Map.of("businessRequest", REQUEST))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        var body = json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        var id = UUID.fromString(body.path("previewId").asText());
        var stored = read(id); var evidence = codec.decode(stored.evidence(), PreviewEvidence.class);
        assertThat(body.path("analysis").path("understanding")).isEqualTo(json.valueToTree(evidence.understanding()));
        assertThat(body.path("robotPlanAssembly")).isEqualTo(json.readTree(json.writeValueAsString(evidence.assembly())));
        assertThat(body.path("analysis").path("understandingStatus").asText()).isEqualTo(evidence.validation().status());
        assertThat(codec.hash(evidence)).isEqualTo(stored.integrityHash());
        var request = json.writeValueAsString(Map.of("previewId", id, "businessName", "Nom", "businessDescription", "Description"));
        var created = mvc.perform(post("/api/test-projects/" + PROJECT + "/scenarios/from-preview")
                        .header(AdminMutationFilter.HEADER, "test-token").contentType("application/json").content(request))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var before = counts();
        var repeated = mvc.perform(post("/api/test-projects/" + PROJECT + "/scenarios/from-preview")
                        .header(AdminMutationFilter.HEADER, "test-token").contentType("application/json").content(request))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(repeated).isEqualTo(created); assertThat(counts()).isEqualTo(before);
        verify(ai, times(1)).generateJson(anyString()); verifyNoMoreInteractions(ai);
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void refusedHttpPreviewWritesNeitherPreviewNorDraft(boolean incomplete) throws Exception {
        var ai = mock(OllamaClient.class);
        when(ai.generateJson(anyString())).thenReturn(json.writeValueAsString(incomplete
                ? new BusinessTestUnderstanding("Test", List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of())
                : new BusinessTestUnderstanding("Consulter les élèves", List.of(), List.of(new BusinessTestUnderstanding.BusinessStep(
                        "Effectuer une action non cataloguée", List.of(), "Le résultat est visible")), List.of(), List.of("Le résultat est visible"),
                        List.of(), List.of(), List.of(), List.of())));
        var mvc = MockMvcBuilders.standaloneSetup(new RobotPlanPreviewController(store, drafts, pipeline(ai)))
                .setMessageConverters(new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(json))
                .setControllerAdvice(new RobotPlanPreviewExceptionHandler()).addFilters(new AdminMutationFilter("test-token")).build();
        var before = counts(); int previewsBefore = count("test_robot_plan_preview");
        var response = mvc.perform(post("/api/test-projects/" + PROJECT + "/test-specifications/previews")
                        .header(AdminMutationFilter.HEADER, "test-token").contentType("application/json")
                        .content(json.writeValueAsString(Map.of("businessRequest", REQUEST))))
                .andExpect(status().isConflict()).andReturn().getResponse();
        var body = json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.path("analysis").size()).isEqualTo(9);
        assertThat(body.has("previewId")).isFalse(); assertThat(body.has("expiresAt")).isFalse();
        assertThat(body.path("robotPlanAssembly").path("plan").isNull()).isTrue();
        assertThat(body.path("robotPlanAssembly").path("traces").size()).isZero();
        assertThat(counts()).isEqualTo(before); assertThat(count("test_robot_plan_preview")).isEqualTo(previewsBefore);
        verify(ai, times(1)).generateJson(anyString()); verifyNoMoreInteractions(ai);
    }
    @Test void differentRepeatConflictsWithoutNewRows() {
        UUID id = preview(); create(id); var before = counts();
        assertThatThrownBy(() -> drafts.create(PROJECT, id, "Different", "Description")).hasMessage("PREVIEW_ALREADY_CONSUMED");
        assertThat(counts()).isEqualTo(before);
    }
    @Test void isolatesProjectsAndAuthorsInRealDatabase() {
        UUID id = preview(); var before = counts();
        assertThatThrownBy(() -> drafts.create(OTHER, id, "Nom", "Description")).hasMessage("PREVIEW_NOT_FOUND");
        var otherAuthor = service(new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.SIMULATED), previews, scenarios);
        assertThatThrownBy(() -> otherAuthor.create(PROJECT, id, "Nom", "Description")).hasMessage("PREVIEW_ACTOR_MISMATCH");
        assertThat(counts()).isEqualTo(before); assertThat(read(id).consumedAt()).isNull();
    }
    @Test void expiredPreviewIsRejected() throws Exception {
        UUID id = preview(); var stored = read(id); var root = (ObjectNode) json.readTree(stored.evidence());
        var expired = Instant.now().minusSeconds(1).truncatedTo(ChronoUnit.MICROS); root.put("expiresAt", expired.toString());
        var e = codec.decode(root.toString(), PreviewEvidence.class);
        jdbc.update("UPDATE edupilot_test.test_robot_plan_preview SET evidence = CAST(? AS jsonb), integrity_hash = ?, expires_at = ? WHERE id = ?",
                codec.encode(e), codec.hash(e), expired.atOffset(ZoneOffset.UTC), id);
        rejected(id, "PREVIEW_EXPIRED");
    }
    @Test void alteredPreviewIsRejected() throws Exception { UUID id = preview(); changeEvidence(id, "businessRequest", "altered", false); rejected(id, "PREVIEW_INTEGRITY_INVALID"); }
    @ParameterizedTest @ValueSource(strings = {"registryVersion", "mappingRulesetVersion"})
    void obsoleteRegistryOrRulesetIsRejected(String field) throws Exception {
        UUID id = preview(); changeEvidence(id, "assembly." + field, "obsolete", true); rejected(id, "PREVIEW_VERSION_MISMATCH");
    }
    @Test void obsoleteCatalogVersionIsRejectedAfterRealVersionChange() throws Exception {
        UUID id = preview();
        transaction.executeWithoutResult(status -> { locks.lockProjectVersion(PROJECT); assertThat(locks.advanceVersion(PROJECT, 1)).isTrue(); locks.markValidated(PROJECT, 2); locks.activate(PROJECT); });
        certify(Instant.now().minusSeconds(1), Instant.now().plusSeconds(899));
        rejected(id, "PREVIEW_VERSION_MISMATCH");
    }
    @Test void invalidV4SignaturePreventsAnyDraftInsertion() throws Exception {
        UUID id = preview(); var stored = certifications.findLatest(PROJECT, 1).orElseThrow();
        var a = json.readValue(stored.report(), RunnerCertification.class);
        var broken = new RunnerCertification(a.projectId(), a.configurationVersion(), a.manifestHash(), a.runnerId(), a.verifierVersion(), a.imageDigest(),
                a.verifiedAt(), a.expiresAt(), a.nonce(), a.resources(), a.keywords(), a.keyId(), Base64.getEncoder().encodeToString(new byte[64]));
        jdbc.update("UPDATE edupilot_test.test_project_robot_resource_certification SET report = CAST(? AS jsonb), attestation_hash = ? WHERE nonce = ?",
                codec.encode(broken), verifier.hash(broken), stored.nonce());
        var before = counts();
        assertThatThrownBy(() -> create(id)).isInstanceOf(ProjectRobotCatalogUnavailableException.class)
                .extracting("catalogEligibilityStatus").isEqualTo("CATALOG_ATTESTATION_INVALID");
        assertThat(counts()).isEqualTo(before); assertThat(read(id).consumedAt()).isNull();
    }
    @Test void expiredV4IsNotRenewedDuringConsumption() throws Exception {
        UUID id = preview(); jdbc.update("DELETE FROM edupilot_test.test_project_robot_resource_certification");
        certify(Instant.now().minusSeconds(1000), Instant.now().minusSeconds(100)); int certificates = count("test_project_robot_resource_certification");
        var before = counts();
        assertThatThrownBy(() -> create(id)).isInstanceOf(ProjectRobotCatalogUnavailableException.class)
                .extracting("catalogEligibilityStatus").isEqualTo("CATALOG_CERTIFICATION_EXPIRED");
        assertThat(counts()).isEqualTo(before); assertThat(count("test_project_robot_resource_certification")).isEqualTo(certificates);
    }
    @Test void v4RecheckedBetweenAnalysisAndPreviewStorage() {
        var a = analysis(); int before = count("test_robot_plan_preview");
        jdbc.update("DELETE FROM edupilot_test.test_project_robot_resource_certification");
        assertThatThrownBy(() -> store.store(PROJECT, a)).isInstanceOf(ProjectRobotCatalogUnavailableException.class);
        assertThat(count("test_robot_plan_preview")).isEqualTo(before);
    }
    @Test void corruptedTraceIsRejectedEvenWithMatchingContentHash() throws Exception {
        UUID id = preview(); var root = (ObjectNode) json.readTree(read(id).evidence());
        ((ObjectNode) root.get("assembly").get("traces").get(0)).put("ruleId", "invented");
        var e = codec.decode(root.toString(), PreviewEvidence.class);
        jdbc.update("UPDATE edupilot_test.test_robot_plan_preview SET evidence = CAST(? AS jsonb), integrity_hash = ? WHERE id = ?", codec.encode(e), codec.hash(e), id);
        rejected(id, "PREVIEW_PLAN_OR_TRACE_INVALID");
    }
    @Test void sqlFailureRollsBackSpringAdvisedServiceWithoutCallerTransaction() {
        UUID id = preview(); var before = counts();
        var failing = new RobotPlanPreviewRepository(jdbc) {
            @Override public void consume(UUID project, UUID preview, String hash, UUID scenario, UUID version) {
                super.consume(project, preview, hash, scenario, version);
                jdbc.update("INSERT INTO edupilot_test.test_robot_scenario_provenance SELECT * FROM edupilot_test.test_robot_scenario_provenance WHERE version_id = ?", version);
            }
        };
        assertThatThrownBy(() -> service(ACTOR, failing, scenarios).create(PROJECT, id, "Nom", "Description")).isInstanceOf(DataAccessException.class);
        assertThat(counts()).isEqualTo(before); assertThat(read(id).consumedAt()).isNull();
        assertThat(create(id)).isNotNull();
    }
    @Test void simultaneousIdenticalConsumptionCreatesExactlyOneDraft() throws Exception {
        UUID id = preview(); int before = count("test_robot_scenario"); var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<DraftScenarioCreationService.DraftReceipt> call = () -> { start.await(); return create(id); };
            var first = pool.submit(call); var second = pool.submit(call); start.countDown();
            assertThat(first.get(15, TimeUnit.SECONDS)).isEqualTo(second.get(15, TimeUnit.SECONDS));
        }
        assertThat(count("test_robot_scenario")).isEqualTo(before + 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario_provenance WHERE preview_id = ?", Integer.class, id)).isEqualTo(1);
    }
    @Test void simultaneousDifferentConsumptionHasOneSuccessAndOneConflict() throws Exception {
        UUID id = preview(); int before = count("test_robot_scenario"); var start = new CountDownLatch(1);
        var success = new AtomicInteger(); var conflict = new AtomicInteger();
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<?>> futures = new ArrayList<>();
            for (String name : List.of("One", "Two")) futures.add(pool.submit(() -> {
                try { start.await(); drafts.create(PROJECT, id, name, "Description"); success.incrementAndGet(); }
                catch (PreviewException e) { assertThat(e.code()).isEqualTo("PREVIEW_ALREADY_CONSUMED"); conflict.incrementAndGet(); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
            }));
            start.countDown(); for (var f : futures) f.get(15, TimeUnit.SECONDS);
        }
        assertThat(success.get()).isEqualTo(1); assertThat(conflict.get()).isEqualTo(1);
        assertThat(count("test_robot_scenario")).isEqualTo(before + 1);
    }
    @Test void concurrentAdminChangeCommitsFirstAndConsumerRejectsWithoutDeadlock() throws Exception {
        UUID id = preview(); var changed = new CountDownLatch(1); var release = new CountDownLatch(1); var attempted = new CountDownLatch(1); var blockedPid = new AtomicInteger();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var mutation = pool.submit(() -> transaction.execute(status -> {
                admin.deactivate(PROJECT, new VersionedCatalogRequest(1L)); changed.countDown(); await(release); return true;
            }));
            try {
                assertThat(changed.await(10, TimeUnit.SECONDS)).isTrue();
                var consumer = pool.submit(() -> transaction.execute(status -> {
                    blockedPid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)); attempted.countDown(); return create(id);
                }));
                assertThat(attempted.await(5, TimeUnit.SECONDS)).isTrue();
                awaitBlocked(blockedPid.get());
                assertThatThrownBy(() -> consumer.get(250, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                release.countDown(); mutation.get(10, TimeUnit.SECONDS);
                assertThatThrownBy(() -> consumer.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(ProjectRobotCatalogUnavailableException.class);
                assertThat(read(id).consumedAt()).isNull();
            } finally { release.countDown(); }
        }
    }
    @Test void consumerCommitsFirstAndAdminChangeWaitsWithoutDeadlock() throws Exception {
        UUID id = preview(); var consumed = new CountDownLatch(1); var release = new CountDownLatch(1); var blockedPid = new AtomicInteger(); var attempted = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var consumer = pool.submit(() -> transaction.execute(status -> { var r = create(id); consumed.countDown(); await(release); return r; }));
            try {
                assertThat(consumed.await(10, TimeUnit.SECONDS)).isTrue();
                var mutation = pool.submit(() -> transaction.execute(status -> {
                    blockedPid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)); attempted.countDown();
                    return admin.deactivate(PROJECT, new VersionedCatalogRequest(1L));
                }));
                assertThat(attempted.await(5, TimeUnit.SECONDS)).isTrue(); awaitBlocked(blockedPid.get());
                assertThatThrownBy(() -> mutation.get(250, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                release.countDown(); assertThat(consumer.get(10, TimeUnit.SECONDS)).isNotNull(); mutation.get(10, TimeUnit.SECONDS);
                assertThat(read(id).consumedAt()).isNotNull();
            } finally { release.countDown(); }
        }
    }
    void awaitBlocked(int pid) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT cardinality(pg_blocking_pids(?)) > 0", Boolean.class, pid))) return;
            Thread.sleep(10);
        }
        throw new AssertionError("Expected PostgreSQL lock wait for backend " + pid);
    }
    void await(CountDownLatch latch) {
        try { if (!latch.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("latch timeout"); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
    }
    @Test void forbiddenRobotPlanSurvivesJsonbButIsRejectedByReconstruction() throws Exception {
        UUID id = preview(); var root = (ObjectNode) json.readTree(read(id).evidence());
        ((ObjectNode) root.get("assembly").get("plan").get("steps").get(0)).put("keyword", "Run Process");
        var e = codec.decode(root.toString(), PreviewEvidence.class);
        jdbc.update("UPDATE edupilot_test.test_robot_plan_preview SET evidence = CAST(? AS jsonb), integrity_hash = ? WHERE id = ?",
                codec.encode(e), codec.hash(e), id);
        rejected(id, "PREVIEW_PLAN_OR_TRACE_INVALID");
    }
    @Test void missingPreviewDoesNotCreateAnyRows() {
        var before = counts(); assertThatThrownBy(() -> create(UUID.randomUUID())).hasMessage("PREVIEW_NOT_FOUND");
        assertThat(counts()).isEqualTo(before);
    }
    @Test void newConsumptionRestEndpointUsesRealTransactionAndRejectsClientAuthority() throws Exception {
        UUID id = preview(); var before = count("test_robot_scenario");
        // Consumption has no analysis dependency: accessing it would fail this test immediately.
        var mvc = MockMvcBuilders.standaloneSetup(new RobotPlanPreviewController(store, drafts, null))
                .setControllerAdvice(new RobotPlanPreviewExceptionHandler()).addFilters(new AdminMutationFilter("isolated-token")).build();
        String url = "/api/test-projects/" + PROJECT + "/scenarios/from-preview";
        String body = codec.encode(Map.of("previewId", id, "businessName", "Nom", "businessDescription", "Description"));
        mvc.perform(post(url).header(AdminMutationFilter.HEADER, "isolated-token").contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.publicationStatus").value("DRAFT"));
        var result = read(id);
        mvc.perform(post(url).header(AdminMutationFilter.HEADER, "isolated-token").contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.versionId").value(result.versionId().toString()));
        mvc.perform(post(url).header(AdminMutationFilter.HEADER, "isolated-token").contentType("application/json").content(body.replace("Nom", "Different")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PREVIEW_ALREADY_CONSUMED"));
        mvc.perform(post(url).header(AdminMutationFilter.HEADER, "isolated-token").header("X-Actor-Id", UUID.randomUUID())
                .contentType("application/json").content(body)).andExpect(status().isBadRequest());
        var extra = new java.util.LinkedHashMap<String, Object>(Map.of("previewId", id, "businessName", "Nom", "businessDescription", "Description"));
        extra.put("robotPlan", Map.of());
        mvc.perform(post(url).header(AdminMutationFilter.HEADER, "isolated-token").contentType("application/json").content(codec.encode(extra)))
                .andExpect(status().isBadRequest());
        assertThat(count("test_robot_scenario")).isEqualTo(before + 1);
    }
    @Test void historicalRestReadsAndSourceFreePublicationRefusalUseRealDatabase() throws Exception {
        var receipt = create(preview());
        var historical = scenarios.createScenario(UUID.randomUUID(), PROJECT, "Historical", null);
        var version = scenarios.createVersion(UUID.randomUUID(), historical.id(), PROJECT, 1, "Old draft", codec.encode(analysis().response().robotPlanAssembly().plan()),
                "historical source", "a".repeat(64), 1);
        var sourceFree = scenarios.createVersion(UUID.randomUUID(), historical.id(), PROJECT, 2, "Old source-free draft",
                version.robotPlanJson(), null, null, 1);
        var failFiles = new RobotFileGenerator(new RobotPlanValidator()) {
            @Override public GeneratedRobotScenario generate(com.scholarmba.ai.robot.model.RobotPlan plan, ProjectRobotCatalogSnapshot catalog) {
                throw new AssertionError("Unexpected source generation");
            }
        };
        var history = transactional(new RobotScenarioManagementService(scenarios, projects, catalogs, new RobotPlanParser(json), failFiles,
                new RobotSuitePublisher(new com.scholarmba.ai.robot.execution.config.RobotRunnerProperties()) {
                    @Override public PublishedRobotSuite publish(GeneratedRobotScenario generated) { throw new AssertionError("Unexpected publication"); }
                }, json));
        var preparation = new ScenarioPreparationRepository(jdbc);
        var draftVerifier = new DeterministicScenarioVerifier(() -> ACTOR, permissions, preparation, scenarios, validation, codec);
        history.setDeterministicPublication(transactional(new ScenarioPublicationService(draftVerifier, preparation,
                new ScenarioPublicationRepository(jdbc, codec), scenarios, failFiles,
                new RobotSuitePublisher(new com.scholarmba.ai.robot.execution.config.RobotRunnerProperties()), codec, manager)));
        var mvc = MockMvcBuilders.standaloneSetup(new RobotScenarioManagementController(history))
                .setControllerAdvice(new RobotScenarioManagementExceptionHandler()).addFilters(new AdminMutationFilter("isolated-token")).build();
        String base = "/api/test-projects/" + PROJECT + "/scenarios";
        mvc.perform(get(base)).andExpect(status().isOk());
        mvc.perform(get(base + "/" + historical.id() + "/versions/" + version.id())).andExpect(status().isOk()).andExpect(jsonPath("$.robotSource").value("historical source"));
        mvc.perform(post(base + "/" + historical.id() + "/versions/" + sourceFree.id() + "/publish")
                .header(AdminMutationFilter.HEADER, "isolated-token")).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SCENARIO_DRAFT_SOURCE_NOT_GENERATED"));
        mvc.perform(post(base + "/" + receipt.scenarioId() + "/versions/" + receipt.versionId() + "/publish")
                .header(AdminMutationFilter.HEADER, "isolated-token")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SOURCE_PREPARATION_REQUIRED"));
    }
}
