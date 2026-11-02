package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.admin.repository.*;
import com.scholarmba.ai.robot.catalog.admin.service.*;
import com.scholarmba.ai.robot.catalog.certification.*;
import com.scholarmba.ai.robot.catalog.project.*;
import com.scholarmba.ai.robot.execution.config.RobotRunnerProperties;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.scenario.preparation.*;
import com.scholarmba.ai.robot.scenario.publication.*;
import com.scholarmba.ai.robot.service.*;
import com.scholarmba.ai.robot.specification.*;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;

/** Explicit opt-in to an EMPTY disposable database; no Docker, Runner, Ollama or P3.7 connection. */
@EnabledIfSystemProperty(named = "edupilot.deterministic-version.jdbc-url",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/edupilot_deterministic_version_test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DeterministicVersionPostgresIntegrationTest {
    static final UUID PROJECT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final ActorIdentity ACTOR = new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.SIMULATED);
    @TempDir static Path artifacts;
    final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    final PreviewCodec codec = new PreviewCodec(json);
    final DeterministicPreviewCodec mac = new DeterministicPreviewCodec(json, "fixture-key",
            "isolated-deterministic-version-proof-fixture-at-least-32-bytes");
    final DeterministicPreviewProofVerifier proofs = new DeterministicPreviewProofVerifier(mac);
    JdbcTemplate jdbc;
    DriverManagerDataSource source;
    DataSourceTransactionManager manager;
    TransactionTemplate transactions;
    RobotPlanPreviewRepository previews;
    DeterministicPreviewRepository evidenceWriter;
    RobotScenarioPersistenceRepository scenarios;
    ScenarioPreparationRepository preparation;
    DeterministicVersionLineageRepository lineage;
    ProjectRobotCatalogAdminReadService reads;
    CertificationRepository certifications;
    CertificationVerifier certificationVerifier;
    CertificationProperties certificationProperties;
    KeyPair key;
    DeterministicPreviewService previewService;
    DeterministicDraftScenarioCreationService oldCreation;
    DeterministicDraftVersionCreationService creation;
    DeterministicScenarioVerifier verifier;
    ScenarioBusinessValidationService business;
    ScenarioPublicationService publication;
    ScenarioSourcePreparationService sourcePreparation;
    RobotSuiteStorage storage;
    PreviewValidationService validation;
    RobotPlanPreviewService authorization;
    DeterministicPreviewSemanticValidator semantic;
    DraftScenarioCreationService.DraftReceipt v1;
    byte[] v1Artifact;
    Path v1File;
    List<String> historical;

    @BeforeAll void setupEmptyScratchDatabaseAndUpgradeHistoricalV1() throws Exception {
        source = new DriverManagerDataSource(System.getProperty("edupilot.deterministic-version.jdbc-url"), "revision_test", "");
        jdbc = new JdbcTemplate(source);
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("edupilot_deterministic_version_test");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.schemata WHERE schema_name='edupilot_test'", Integer.class))
                .as("Never run against an existing application schema").isZero();
        flyway("20").migrate();
        manager = new DataSourceTransactionManager(source); transactions = new TransactionTemplate(manager);
        jdbc.update("UPDATE edupilot_test.test_project SET configuration_version=4 WHERE id=?", PROJECT);
        markFixtureCatalogValidated(4);
        jdbc.update("UPDATE edupilot_test.robot_resource SET sha256=?, physical_verified_at=CURRENT_TIMESTAMP", "a".repeat(64));
        var projects = new TestProjectRepository(jdbc);
        var adminRepository = new RobotCatalogAdminRepository(jdbc);
        var catalogLocks = new RobotCatalogAdminWriteRepository(jdbc);
        reads = new ProjectRobotCatalogAdminReadService(projects, adminRepository, new RobotResourceRegistryRepository(jdbc));
        certifications = new CertificationRepository(jdbc);
        certificationProperties = new CertificationProperties(); certificationProperties.setRunnerId("fixture-runner");
        certificationProperties.setImageDigest("sha256:" + "b".repeat(64)); certificationProperties.setKeyId("fixture-signing-key");
        key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        certificationProperties.setPublicKey(Base64.getEncoder().encodeToString(key.getPublic().getEncoded()));
        certificationVerifier = new CertificationVerifier(certificationProperties, json);
        insertSyntheticSignedAttestation();
        var profiles = new ProjectRobotProfileRepository(jdbc);
        var catalogs = new ProjectRobotCatalogService(projects, new RobotResourceRepository(jdbc),
                new ProjectRobotKeywordRepository(jdbc), profiles, reads,
                new CertifiedCatalogEligibilityService(certifications, certificationVerifier, json));
        var logicalValidation = new ProjectRobotCatalogValidationService(reads);
        var designs = new DesignCatalogService(projects, catalogs, profiles, reads, logicalValidation);
        previews = new RobotPlanPreviewRepository(jdbc); evidenceWriter = new DeterministicPreviewRepository(jdbc);
        scenarios = new RobotScenarioPersistenceRepository(jdbc); preparation = new ScenarioPreparationRepository(jdbc);
        lineage = new DeterministicVersionLineageRepository(jdbc);
        var registry = new RobotCapabilityRegistry(); var planValidator = new RobotPlanValidator();
        var assembler = new DeterministicRobotPlanAssembler(registry, planValidator);
        validation = new PreviewValidationService(catalogLocks, previews, projects, catalogs,
                new BusinessUnderstandingValidator(), new BusinessToRobotMappingService(), assembler, codec);
        validation.setDesignCatalogs(designs);
        ProjectAuthorizationService permissions = (actor, project, permission) -> {
            if (!PROJECT.equals(project) || !ACTOR.equals(actor)) throw new PreviewException(403, "PROJECT_PERMISSION_DENIED");
        };
        authorization = new RobotPlanPreviewService(() -> ACTOR, permissions, validation, previews, certifications, codec, Duration.ofMinutes(10));
        var mapping = new DeterministicScenarioMappingService(registry, planValidator);
        semantic = new DeterministicPreviewSemanticValidator(mapping, assembler, certifications, codec);
        previewService = proxy(new DeterministicPreviewService(authorization, validation, mapping, assembler,
                evidenceWriter, mac, codec, Duration.ofMinutes(10)));
        oldCreation = proxy(new DeterministicDraftScenarioCreationService(authorization, validation, previews,
                evidenceWriter, scenarios, proofs, semantic, codec));
        verifier = new DeterministicScenarioVerifier(() -> ACTOR, permissions, preparation, scenarios, validation, codec, mac, proofs, semantic);
        business = proxy(new ScenarioBusinessValidationService(verifier, preparation, codec));
        var generator = new RobotFileGenerator(planValidator);
        var properties = new RobotRunnerProperties(); properties.setTestsDirectory(artifacts);
        storage = new RobotSuitePublisher(properties);
        sourcePreparation = proxy(new ScenarioSourcePreparationService(verifier, preparation, generator, certifications, codec));
        publication = new ScenarioPublicationService(verifier, preparation, new ScenarioPublicationRepository(jdbc, codec),
                scenarios, generator, storage, codec, manager);
        // Full isolated historical lifecycle: authenticated preview, approval, generation and file publication.
        // No Robot process or physical certification endpoint is called.
        v1 = oldCreation.create(PROJECT, new DeterministicDraftRequest(preview(), "Historical scenario", "Historical V1"));
        var review = business.review(PROJECT, v1.scenarioId(), v1.versionId());
        var approval = business.validate(PROJECT, v1.scenarioId(), v1.versionId(), review.contentHash(), "fixture-v1-approval");
        sourcePreparation.prepare(PROJECT, v1.scenarioId(), v1.versionId(), approval.id(), review.contentHash());
        var published = publication.publish(PROJECT, v1.scenarioId(), v1.versionId());
        v1File = artifacts.resolve(published.publishedSuiteReference()); v1Artifact = Files.readAllBytes(v1File);
        var before = snapshotAll();
        assertThat(flyway(null).migrate().migrationsExecuted).isEqualTo(2);
        assertThat(snapshotAll()).isEqualTo(before);
        assertThat(lineage.find(PROJECT, v1.scenarioId(), v1.versionId())).isEmpty();
        jdbc.update("UPDATE edupilot_test.test_project SET configuration_version=5 WHERE id=?", PROJECT);
        markFixtureCatalogValidated(5); insertSyntheticSignedAttestation();
        historical = snapshotHistorical();
        creation = newCreation(evidenceWriter);
    }

    private Flyway flyway(String target) {
        var config = Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .createSchemas(true).locations("classpath:db/test-platform");
        if (target != null) config.target(target);
        return config.load();
    }
    @SuppressWarnings("unchecked") private <T> T proxy(T target) {
        var factory = new ProxyFactory(target); factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return (T) factory.getProxy();
    }
    private DeterministicDraftVersionCreationService newCreation(DeterministicPreviewRepository writer) {
        return proxy(new DeterministicDraftVersionCreationService(authorization, validation, preparation, previews,
                writer, scenarios, lineage, proofs, semantic, codec));
    }
    private void markFixtureCatalogValidated(long version) {
        jdbc.update("UPDATE edupilot_test.test_project_robot_profile SET validated_configuration_version=?, "
                + "validated_at=CURRENT_TIMESTAMP - INTERVAL '1 minute', activated_at=CURRENT_TIMESTAMP, "
                + "catalog_configured=TRUE, resources_configured=TRUE, design_enabled=TRUE WHERE project_id=?", version, PROJECT);
    }
    private void insertSyntheticSignedAttestation() throws Exception {
        ProjectRobotCatalogAdminView view = reads.load(PROJECT);
        Instant at = Instant.now().minusSeconds(5).truncatedTo(ChronoUnit.MICROS);
        var unsigned = new RunnerCertification(PROJECT, view.configurationVersion(),
                certificationVerifier.hash(RobotCatalogManifestFactory.from(view)), certificationProperties.getRunnerId(),
                "fixture", certificationProperties.getImageDigest(), at, at.plus(10, ChronoUnit.DAYS), UUID.randomUUID().toString(),
                view.resources().stream().filter(r -> r.registryActive() && Boolean.TRUE.equals(r.associationActive()))
                        .map(r -> new RunnerCertification.Resource(r.relativePath(), r.sha256())).toList(),
                view.keywords().stream().filter(k -> k.active()).map(k -> new RunnerCertification.Keyword(k.name(), true,
                        k.arguments().stream().map(a -> a.name()).toList())).toList(), certificationProperties.getKeyId(), null);
        var canonical = json.copy().configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
                .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);
        var signer = Signature.getInstance("Ed25519"); signer.initSign(key.getPrivate()); signer.update(canonical.writeValueAsBytes(unsigned));
        var signed = new RunnerCertification(unsigned.projectId(), unsigned.configurationVersion(), unsigned.manifestHash(),
                unsigned.runnerId(), unsigned.verifierVersion(), unsigned.imageDigest(), unsigned.verifiedAt(), unsigned.expiresAt(),
                unsigned.nonce(), unsigned.resources(), unsigned.keywords(), unsigned.keyId(), Base64.getEncoder().encodeToString(signer.sign()));
        certifications.insert(UUID.randomUUID(), PROJECT, view.configurationVersion(), signed.manifestHash(), signed.runnerId(),
                signed.verifierVersion(), signed.imageDigest(), signed.keyId(), at, signed.expiresAt(), signed.nonce(),
                certificationVerifier.hash(signed), signed.signature(), canonical.writeValueAsString(signed));
    }
    private UUID preview() {
        return previewService.create(PROJECT, new DeterministicPreviewRequest("Verify shell", "Current definition",
                List.of(new DeterministicPreviewRequest.Step(BusinessCapabilityType.SHELL_VERIFICATION, Map.of())))).previewId();
    }
    private DeterministicVersionDraftRequest request(UUID preview) { return new DeterministicVersionDraftRequest(preview, v1.versionId(), "Current V2"); }
    private List<String> snapshotAll() {
        var result = new ArrayList<String>();
        var tables = jdbc.queryForList("SELECT tablename FROM pg_tables WHERE schemaname='edupilot_test' AND tablename NOT IN ('flyway_schema_history','test_robot_scenario_version_lineage','test_robot_structured_edit','test_robot_finalization_work','test_robot_finalization_history','test_robot_finalization_proposal') ORDER BY tablename", String.class);
        for (String table : tables) result.add(jdbc.queryForObject("SELECT coalesce(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text),'[]'::jsonb)::text FROM edupilot_test." + table + " t", String.class));
        return result;
    }
    private List<String> snapshotHistorical() {
        var result = new ArrayList<String>();
        result.add(jdbc.queryForObject("SELECT to_jsonb(t)::text FROM edupilot_test.test_robot_scenario_version t WHERE id=?", String.class, v1.versionId()));
        for (String table : List.of("test_robot_scenario_provenance", "test_robot_business_validation", "test_robot_source_preparation", "test_robot_publication_operation"))
            result.add(jdbc.queryForObject("SELECT jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text FROM edupilot_test." + table + " t WHERE version_id=?", String.class, v1.versionId()));
        result.add(jdbc.queryForObject("SELECT to_jsonb(t)::text FROM edupilot_test.test_robot_plan_preview t WHERE version_id=?", String.class, v1.versionId()));
        result.add(jdbc.queryForObject("SELECT jsonb_agg(to_jsonb(t) ORDER BY configuration_version)::text FROM edupilot_test.test_project_robot_resource_certification t WHERE project_id=?", String.class, PROJECT));
        return result;
    }
    @AfterEach void historicalProofsAndArtifactRemainUnchanged() throws Exception {
        if (historical != null) {
            assertThat(snapshotHistorical()).isEqualTo(historical);
            assertThat(Files.readAllBytes(v1File)).containsExactly(v1Artifact);
        }
    }

    @Test @Order(1) void createsV2UnderCurrentCatalogWithOwnValidProvenanceAndLineage() {
        var id = preview(); var receipt = creation.create(PROJECT, v1.scenarioId(), request(id));
        assertThat(receipt.versionNumber()).isEqualTo(2); assertThat(receipt.publicationStatus()).isEqualTo("DRAFT");
        var version = scenarios.findVersionById(PROJECT, receipt.versionId()).orElseThrow();
        assertThat(version.catalogConfigurationVersion()).isEqualTo(5);
        assertThat(version.robotSource()).isNull(); assertThat(version.robotSourceSha256()).isNull();
        assertThat(lineage.find(PROJECT, v1.scenarioId(), receipt.versionId()).orElseThrow().baseVersionId()).isEqualTo(v1.versionId());
        var review = business.review(PROJECT, v1.scenarioId(), receipt.versionId());
        assertThat(review.deterministicProvenance().id()).isEqualTo(id);
        assertThat(review.deterministicProvenance().catalogConfigurationVersion()).isEqualTo(5);
        assertThat(scenarios.findVersionById(PROJECT, v1.versionId()).orElseThrow().catalogConfigurationVersion()).isEqualTo(4);
    }
    @Test void identicalRequestReturnsSameVersionAndDifferentRequestCannotReusePreview() {
        var id = preview(); var body = request(id);
        var first = creation.create(PROJECT, v1.scenarioId(), body);
        assertThat(creation.create(PROJECT, v1.scenarioId(), body)).isEqualTo(first);
        assertPreviewCode(() -> creation.create(PROJECT, v1.scenarioId(), new DeterministicVersionDraftRequest(id, v1.versionId(), "Different")), "PREVIEW_ALREADY_CONSUMED");
        assertPreviewCode(() -> creation.create(PROJECT, v1.scenarioId(), new DeterministicVersionDraftRequest(id, first.versionId(), "Current V2")), "PREVIEW_ALREADY_CONSUMED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario_provenance WHERE preview_id=?", Integer.class, id)).isEqualTo(1);
    }
    @ParameterizedTest @ValueSource(strings = {"expired", "mac", "catalog", "plan", "key"})
    void invalidProofNeverCreatesVersionOrConsumesPreview(String anomaly) {
        UUID id = preview(); var row = transactions.execute(s -> previews.lock(PROJECT, id).orElseThrow());
        var evidence = mac.decode(row.evidence(), DeterministicPreviewEvidence.class);
        ObjectNode node = json.valueToTree(evidence);
        if (anomaly.equals("expired")) {
            node.set("createdAt", json.valueToTree(Instant.now().minusSeconds(120).truncatedTo(ChronoUnit.MICROS)));
            node.set("expiresAt", json.valueToTree(Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MICROS)));
        }
        if (anomaly.equals("catalog")) node.put("catalogConfigurationVersion", 4);
        if (anomaly.equals("key")) node.put("integrityKeyId", "unknown-key");
        if (anomaly.equals("plan")) node.put("mappingRulesetVersion", "changed-rules");
        var changed = mac.decode(node.toString(), DeterministicPreviewEvidence.class);
        jdbc.update("UPDATE edupilot_test.test_robot_plan_preview SET evidence=CAST(? AS jsonb),integrity_hash=?,expires_at=? WHERE id=?",
                mac.encode(changed), anomaly.equals("mac") || anomaly.equals("key") ? "0".repeat(64) : mac.authenticate(changed), changed.expiresAt().atOffset(ZoneOffset.UTC), id);
        int before = versionCount();
        assertThatThrownBy(() -> creation.create(PROJECT, v1.scenarioId(), request(id))).isInstanceOf(PreviewException.class);
        assertThat(versionCount()).isEqualTo(before);
        assertThat(transactions.execute(s -> previews.lock(PROJECT, id).orElseThrow()).consumedAt()).isNull();
    }
    @Test void wrongScenarioOrProjectBaseAndArchivedScenarioAreRejected() {
        var other = oldCreation.create(PROJECT, new DeterministicDraftRequest(preview(), "Other", "Other"));
        UUID id = preview();
        assertPreviewCode(() -> creation.create(PROJECT, v1.scenarioId(), new DeterministicVersionDraftRequest(id, other.versionId(), "Wrong")), "SCENARIO_VERSION_NOT_FOUND");
        UUID project = UUID.randomUUID(), scenario = UUID.randomUUID(), base = UUID.randomUUID();
        jdbc.update("INSERT INTO edupilot_test.test_project(id,technical_key,name,application_type) VALUES (?,'foreign-project','Foreign','WEB')", project);
        scenarios.createScenario(scenario, project, "Foreign", null);
        scenarios.createVersion(base, scenario, project, 1, "Foreign", "{}", null, null, 5);
        assertPreviewCode(() -> creation.create(PROJECT, v1.scenarioId(), new DeterministicVersionDraftRequest(id, base, "Wrong")), "SCENARIO_VERSION_NOT_FOUND");
        scenarios.archiveScenario(PROJECT, other.scenarioId());
        assertPreviewCode(() -> creation.create(PROJECT, other.scenarioId(), new DeterministicVersionDraftRequest(id, other.versionId(), "Archived")), "SCENARIO_ARCHIVED");
        assertThat(transactions.execute(s -> previews.lock(PROJECT, id).orElseThrow()).consumedAt()).isNull();
    }
    @Test void failureAtConsumptionRollsBackVersionProvenanceAndLineage() {
        UUID id = preview(); int before = versionCount();
        var broken = new RobotPlanPreviewRepository(jdbc) {
            @Override public void consume(UUID p, UUID i, String h, UUID s, UUID v) { throw new PreviewException(409, "INJECTED_CONSUMPTION_FAILURE"); }
        };
        var service = proxy(new DeterministicDraftVersionCreationService(authorization, validation, preparation, broken,
                evidenceWriter, scenarios, lineage, proofs, semantic, codec));
        assertPreviewCode(() -> service.create(PROJECT, v1.scenarioId(), request(id)), "INJECTED_CONSUMPTION_FAILURE");
        assertThat(versionCount()).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario_provenance WHERE preview_id=?", Integer.class, id)).isZero();
        assertThat(transactions.execute(s -> previews.lock(PROJECT, id).orElseThrow()).consumedAt()).isNull();
    }
    private int versionCount() { return jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario_version WHERE scenario_id=?", Integer.class, v1.scenarioId()); }
    private void assertPreviewCode(Runnable operation, String code) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(PreviewException.class, e -> assertThat(e.code()).isEqualTo(code));
    }
    private List<Object> race(Callable<?> a, Callable<?> b) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Object> left = () -> { barrier.await(5, TimeUnit.SECONDS); try { return a.call(); } catch (PreviewException e) { return e.code(); } };
            Callable<Object> right = () -> { barrier.await(5, TimeUnit.SECONDS); try { return b.call(); } catch (PreviewException e) { return e.code(); } };
            var f1 = pool.submit(left); var f2 = pool.submit(right);
            return List.of(f1.get(20, TimeUnit.SECONDS), f2.get(20, TimeUnit.SECONDS));
        }
    }
    @Test void concurrentIdenticalRequestsCreateExactlyOneVersion() throws Exception {
        UUID id = preview(); int before = versionCount();
        var results = race(() -> creation.create(PROJECT, v1.scenarioId(), request(id)), () -> creation.create(PROJECT, v1.scenarioId(), request(id)));
        assertThat(results.get(0)).isEqualTo(results.get(1)); assertThat(versionCount()).isEqualTo(before + 1);
    }
    @Test void concurrentDifferentRequestsOnSamePreviewHaveOneWinner() throws Exception {
        UUID id = preview(); int before = versionCount();
        var results = race(() -> creation.create(PROJECT, v1.scenarioId(), request(id)),
                () -> creation.create(PROJECT, v1.scenarioId(), new DeterministicVersionDraftRequest(id, v1.versionId(), "Other request")));
        assertThat(results.stream().filter(DraftScenarioCreationService.DraftReceipt.class::isInstance).count()).isEqualTo(1);
        assertThat(results).contains("PREVIEW_ALREADY_CONSUMED"); assertThat(versionCount()).isEqualTo(before + 1);
    }
    @Test void differentPreviewsCanBranchConcurrentlyFromSameHistoricalBase() throws Exception {
        UUID a = preview(), b = preview();
        var results = race(() -> creation.create(PROJECT, v1.scenarioId(), request(a)), () -> creation.create(PROJECT, v1.scenarioId(), request(b)));
        var first = (DraftScenarioCreationService.DraftReceipt) results.get(0); var second = (DraftScenarioCreationService.DraftReceipt) results.get(1);
        assertThat(Math.abs(first.versionNumber() - second.versionNumber())).isEqualTo(1);
        assertThat(first.versionId()).isNotEqualTo(second.versionId());
        for (var r : List.of(first, second)) assertThat(lineage.find(PROJECT, v1.scenarioId(), r.versionId()).orElseThrow().baseVersionId()).isEqualTo(v1.versionId());
    }
    @Test void oldAndNewCreationCompeteSafelyForSamePreview() throws Exception {
        UUID id = preview();
        var results = race(() -> creation.create(PROJECT, v1.scenarioId(), request(id)),
                () -> oldCreation.create(PROJECT, new DeterministicDraftRequest(id, "New scenario", "Independent V1")));
        assertThat(results.stream().filter(DraftScenarioCreationService.DraftReceipt.class::isInstance).count()).isEqualTo(1);
        assertThat(results).contains("PREVIEW_ALREADY_CONSUMED");
    }
    @Test void lifecycleReviewAndNewVersionDoNotDeadlock() throws Exception {
        var current = creation.create(PROJECT, v1.scenarioId(), request(preview())); UUID next = preview();
        var results = race(() -> business.review(PROJECT, v1.scenarioId(), current.versionId()),
                () -> creation.create(PROJECT, v1.scenarioId(), request(next)));
        assertThat(results.get(0)).isInstanceOf(PreparationContracts.Review.class);
        assertThat(results.get(1)).isInstanceOf(DraftScenarioCreationService.DraftReceipt.class);
    }
    @Test void lineageCannotBeReassignedDeletedOrPointAtAnotherScenario() {
        var created = creation.create(PROJECT, v1.scenarioId(), request(preview()));
        assertThatThrownBy(() -> jdbc.update("UPDATE edupilot_test.test_robot_scenario_version_lineage SET base_version_id=? WHERE version_id=?", created.versionId(), created.versionId()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM edupilot_test.test_robot_scenario_version_lineage WHERE version_id=?", created.versionId()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        var other = oldCreation.create(PROJECT, new DeterministicDraftRequest(preview(), "Unrelated", "Unrelated"));
        assertThatThrownBy(() -> lineage.insert(PROJECT, other.scenarioId(), other.versionId(), v1.versionId(), "a".repeat(64)))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> lineage.insert(PROJECT, v1.scenarioId(), v1.versionId(), created.versionId(), "a".repeat(64)))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void missingOrTamperedProvenanceBlocksBusinessValidationAndPublication() {
        var unproven = scenarios.createNextVersion(UUID.randomUUID(), v1.scenarioId(), PROJECT, "Unproven", "{}", null, null, 5);
        assertPreviewCode(() -> business.review(PROJECT, v1.scenarioId(), unproven.id()), "DETERMINISTIC_PROVENANCE_REQUIRED");
        assertPreviewCode(() -> business.validate(PROJECT, v1.scenarioId(), unproven.id(), "a".repeat(64), "unproven"), "DETERMINISTIC_PROVENANCE_REQUIRED");
        assertPreviewCode(() -> publication.publish(PROJECT, v1.scenarioId(), unproven.id()), "DETERMINISTIC_PROVENANCE_REQUIRED");
        var created = creation.create(PROJECT, v1.scenarioId(), request(preview()));
        jdbc.update("UPDATE edupilot_test.test_robot_scenario_provenance SET integrity_hash=? WHERE version_id=?", "0".repeat(64), created.versionId());
        assertPreviewCode(() -> business.review(PROJECT, v1.scenarioId(), created.versionId()), "SCENARIO_PROVENANCE_INTEGRITY_INVALID");
        assertPreviewCode(() -> business.validate(PROJECT, v1.scenarioId(), created.versionId(), "a".repeat(64), "tampered"), "SCENARIO_PROVENANCE_INTEGRITY_INVALID");
        assertPreviewCode(() -> publication.publish(PROJECT, v1.scenarioId(), created.versionId()), "SCENARIO_PROVENANCE_INTEGRITY_INVALID");
    }
    @Test void newVersionCanFollowFullVerifiedLifecycleWithoutAnyRobotExecution() {
        var created = creation.create(PROJECT, v1.scenarioId(), request(preview()));
        var review = business.review(PROJECT, v1.scenarioId(), created.versionId());
        var approval = business.validate(PROJECT, v1.scenarioId(), created.versionId(), review.contentHash(), UUID.randomUUID().toString());
        sourcePreparation.prepare(PROJECT, v1.scenarioId(), created.versionId(), approval.id(), review.contentHash());
        var published = publication.publish(PROJECT, v1.scenarioId(), created.versionId());
        assertThat(published.publicationStatus()).isEqualTo(RobotScenarioVersionPublicationStatus.PUBLISHED);
        var admission = new com.scholarmba.ai.robot.scenario.execution.ScenarioExecutionAdmissionService(verifier,
                preparation, new ScenarioPublicationRepository(jdbc, codec), storage, codec, certificationProperties, certifications);
        var accepted = transactions.execute(status -> admission.admit(PROJECT, v1.scenarioId(), created.versionId()));
        assertThat(accepted.suiteReference()).isEqualTo(published.publishedSuiteReference());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_execution", Integer.class)).isZero();
    }
    @Test void idempotentRetryDoesNotRequireNewProofAfterCatalogAdvances() {
        UUID id = preview(); var original = creation.create(PROJECT, v1.scenarioId(), request(id));
        transactions.executeWithoutResult(status -> {
            jdbc.update("UPDATE edupilot_test.test_project SET configuration_version=6 WHERE id=?", PROJECT);
            assertThat(creation.create(PROJECT, v1.scenarioId(), request(id))).isEqualTo(original);
            status.setRollbackOnly();
        });
    }
    @Test void historicalAllocationAndNewVersionDoNotDeadlockOrReuseNumbers() throws Exception {
        var current = creation.create(PROJECT, v1.scenarioId(), request(preview())); UUID id = preview();
        var stored = scenarios.findVersionById(PROJECT, current.versionId()).orElseThrow();
        var result = race(() -> transactions.execute(status -> scenarios.createNextVersion(UUID.randomUUID(), v1.scenarioId(), PROJECT,
                        "Legacy allocation", stored.robotPlanJson(), null, null, 5)),
                () -> creation.create(PROJECT, v1.scenarioId(), request(id)));
        var legacy = (StoredRobotScenarioVersion) result.get(0);
        var deterministic = (DraftScenarioCreationService.DraftReceipt) result.get(1);
        assertThat(legacy.versionNumber()).isNotEqualTo(deterministic.versionNumber());
    }

    @Test void historicalSchemaOneProofStillUsesCurrentPhysicalCatalogChecks() {
        var catalog = transactions.execute(status -> validation.catalog(PROJECT));
        var certification = certifications.findCurrent(PROJECT, 5).orElseThrow();
        var definition = new DeterministicScenarioDefinition("Historical proof format",
                List.of(new DeterministicScenarioDefinition.Step(BusinessCapabilityType.SHELL_VERIFICATION, Map.of())));
        var registry = new RobotCapabilityRegistry(); var validator = new RobotPlanValidator();
        var mapping = new DeterministicScenarioMappingService(registry, validator).map(definition, catalog);
        var assembly = new DeterministicRobotPlanAssembler(registry, validator).assemble(definition, mapping, catalog);
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var evidence = new DeterministicPreviewEvidence(1, UUID.randomUUID(), PROJECT, ACTOR, "DETERMINISTIC",
                now, now.plusSeconds(600), definition.name(), "Schema 1", definition.steps(), 5, codec.hash(catalog),
                certification.manifestHash(), certification.attestationHash(), certification.verifiedAt(), certification.expiresAt(),
                mapping.registryVersion(), mapping.mappingRulesetVersion(), mac.keyId(), mapping, assembly);
        evidenceWriter.insert(evidence, mac.encode(evidence), mac.authenticate(evidence));
        var created = creation.create(PROJECT, v1.scenarioId(), request(evidence.id()));
        assertThat(business.review(PROJECT, v1.scenarioId(), created.versionId()).deterministicProvenance().schemaVersion()).isEqualTo(1);
    }
    @Test void missingLineageFailsClosedOnIdempotentRetryWithoutCreatingAnotherVersion() {
        UUID id = preview(); creation.create(PROJECT, v1.scenarioId(), request(id)); int before = versionCount();
        var unavailable = new DeterministicVersionLineageRepository(jdbc) {
            @Override public Optional<Lineage> find(UUID p, UUID s, UUID v) { return Optional.empty(); }
        };
        var service = proxy(new DeterministicDraftVersionCreationService(authorization, validation, preparation, previews,
                evidenceWriter, scenarios, unavailable, proofs, semantic, codec));
        assertPreviewCode(() -> service.create(PROJECT, v1.scenarioId(), request(id)), "PREVIEW_RESULT_MISSING");
        assertThat(versionCount()).isEqualTo(before);
    }
    @Test void concurrentArchiveCommitsWithoutDeadlockAndCreationSeesArchivedState() throws Exception {
        var other = oldCreation.create(PROJECT, new DeterministicDraftRequest(preview(), "Archive race", "Archive race"));
        UUID id = preview(); var locked = new CountDownLatch(1); var finish = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var archiver = pool.submit(() -> transactions.execute(status -> {
                preparation.lockScenarioAndVersion(PROJECT, other.scenarioId(), other.versionId()); locked.countDown();
                try { if (!finish.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Archive release timeout"); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
                return scenarios.archiveScenario(PROJECT, other.scenarioId());
            }));
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
            var creator = pool.submit(() -> {
                try { creation.create(PROJECT, other.scenarioId(), new DeterministicVersionDraftRequest(id, other.versionId(), "Race")); return "created"; }
                catch (PreviewException e) { return e.code(); }
            });
            finish.countDown();
            assertThat(archiver.get(15, TimeUnit.SECONDS)).isPresent();
            assertThat(creator.get(15, TimeUnit.SECONDS)).isEqualTo("SCENARIO_ARCHIVED");
        } finally { finish.countDown(); }
        assertThat(transactions.execute(status -> previews.lock(PROJECT, id).orElseThrow()).consumedAt()).isNull();
    }

    private StructuredScenarioVersionService editor() {
        ProjectAuthorizationService permissions = (actor, project, permission) -> {
            if (!PROJECT.equals(project) || !ACTOR.equals(actor)) throw new PreviewException(403, "PROJECT_PERMISSION_DENIED");
        };
        var origins = new com.scholarmba.ai.robot.scenario.provenance.ScenarioProvenanceService(() -> ACTOR,
                permissions, new TestProjectRepository(jdbc), scenarios, preparation, codec, mac, proofs);
        var service=new StructuredScenarioVersionService(verifier, origins, scenarios, preparation, lineage, validation,
                previewService, creation, previews, proofs, semantic, new RobotCapabilityRegistry(), new RobotPlanValidator(), codec, jdbc);
        service.setHumanPreviews(humanPreviews());return proxy(service);
    }
    private DraftScenarioCreationService.DraftReceipt publishedTitleScenario() {
        var p=previewService.create(PROJECT, new DeterministicPreviewRequest("Afficher les élèves", "Afficher les élèves et vérifier le titre",
                List.of(new DeterministicPreviewRequest.Step(BusinessCapabilityType.NAVIGATION, Map.of("route","/eleves")),
                        new DeterministicPreviewRequest.Step(BusinessCapabilityType.PAGE_TITLE_VERIFICATION, Map.of("expectedTitle","élèves")))));
        var draft=oldCreation.create(PROJECT,new DeterministicDraftRequest(p.previewId(),"Title fixture", "Afficher les élèves et vérifier le titre"));
        var review=business.review(PROJECT,draft.scenarioId(),draft.versionId());
        var approval=business.validate(PROJECT,draft.scenarioId(),draft.versionId(),review.contentHash(),UUID.randomUUID().toString());
        sourcePreparation.prepare(PROJECT,draft.scenarioId(),draft.versionId(),approval.id(),review.contentHash());
        publication.publish(PROJECT,draft.scenarioId(),draft.versionId());
        return draft;
    }
    private StructuredScenarioVersionService.Command editCommand(String token, com.scholarmba.ai.robot.model.RobotPlan plan) {
        return new StructuredScenarioVersionService.Command(token,UUID.randomUUID().toString(),plan);
    }
    private com.scholarmba.ai.robot.model.RobotPlan titlePlan(StructuredScenarioVersionService.EditView view, String title) {
        return new com.scholarmba.ai.robot.model.RobotPlan("1.0",view.plan().name(),List.of(view.plan().steps().get(0),
                new com.scholarmba.ai.robot.model.RobotStep("Verifier le titre de page",List.of(title))));
    }
    @Test void structuredDerivationEditingAndRepreparationRetainOldEvidenceAndPublishIndependently() {
        var service=editor(); var source=publishedTitleScenario();
        var original=scenarios.findVersionById(PROJECT,source.versionId()).orElseThrow();
        var originalProof=transactions.execute(t->preparation.provenance(PROJECT,source.versionId()).orElseThrow());
        var base=service.read(PROJECT,source.scenarioId(),source.versionId());
        var command=editCommand(base.editToken(),null);
        var child=service.derive(PROJECT,source.scenarioId(),source.versionId(),command);
        assertThat(child.versionNumber()).isEqualTo(2);
        assertThat(service.derive(PROJECT,source.scenarioId(),source.versionId(),command)).isEqualTo(child);
        assertThat(preparation.validations(PROJECT,child.versionId())).isEmpty();
        var edit=service.read(PROJECT,source.scenarioId(),child.versionId());
        assertThat(edit.sourceVersionId()).isEqualTo(source.versionId());
        var oldReview=business.review(PROJECT,source.scenarioId(),child.versionId());
        var oldApproval=business.validate(PROJECT,source.scenarioId(),child.versionId(),oldReview.contentHash(),UUID.randomUUID().toString());
        sourcePreparation.prepare(PROJECT,source.scenarioId(),child.versionId(),oldApproval.id(),oldReview.contentHash());
        var savedCommand=editCommand(edit.editToken(),titlePlan(edit,"Eleves | Scholar MBA"));
        var saved=service.save(PROJECT,source.scenarioId(),child.versionId(),savedCommand);
        assertThat(service.save(PROJECT,source.scenarioId(),child.versionId(),savedCommand)).isEqualTo(saved);
        assertThat(saved.origin()).isEqualTo("STRUCTURED_EDIT");
        assertThat(saved.plan().steps().get(1).arguments()).containsExactly("Eleves | Scholar MBA");
        assertThat(scenarios.findVersionById(PROJECT,child.versionId()).orElseThrow().robotSource()).isNull();
        assertThat(preparation.preparation(PROJECT,child.versionId())).isEmpty();
        var review=business.review(PROJECT,source.scenarioId(),child.versionId());
        assertThat(review.contentHash()).isNotEqualTo(oldReview.contentHash());
        assertPreviewCode(()->sourcePreparation.prepare(PROJECT,source.scenarioId(),child.versionId(),oldApproval.id(),review.contentHash()),"BUSINESS_VALIDATION_STALE");
        var approval=business.validate(PROJECT,source.scenarioId(),child.versionId(),review.contentHash(),UUID.randomUUID().toString());
        sourcePreparation.prepare(PROJECT,source.scenarioId(),child.versionId(),approval.id(),review.contentHash());
        assertThat(preparation.validations(PROJECT,child.versionId())).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_source_preparation WHERE version_id=?",Integer.class,child.versionId())).isEqualTo(2);
        var published=publication.publish(PROJECT,source.scenarioId(),child.versionId());
        assertThat(published.robotSource()).contains("Verifier le titre de page    Eleves | Scholar MBA");
        assertThat(published.publishedSuiteReference()).isNotEqualTo(original.publishedSuiteReference());
        assertThat(scenarios.findVersionById(PROJECT,source.versionId()).orElseThrow()).isEqualTo(original);
        var unchangedProof=transactions.execute(t->preparation.provenance(PROJECT,source.versionId()).orElseThrow());
        assertThat(unchangedProof).isEqualTo(originalProof);
        assertPreviewCode(()->service.save(PROJECT,source.scenarioId(),source.versionId(),editCommand(base.editToken(),base.plan())),"SCENARIO_VERSION_NOT_DRAFT");
        var admission=new com.scholarmba.ai.robot.scenario.execution.ScenarioExecutionAdmissionService(verifier,preparation,
                new ScenarioPublicationRepository(jdbc,codec),storage,codec,certificationProperties,certifications);
        var first=transactions.execute(t->admission.admit(PROJECT,source.scenarioId(),source.versionId()));
        var second=transactions.execute(t->admission.admit(PROJECT,source.scenarioId(),child.versionId()));
        assertThat(first.suiteReference()).isNotEqualTo(second.suiteReference());
    }
    @Test void structuredEditsRejectStaleCommandsChangedKeywordsUnsafeArgumentsAndForeignScope() throws Exception {
        var service=editor(); var source=publishedTitleScenario(); var base=service.read(PROJECT,source.scenarioId(),source.versionId());
        var child=service.derive(PROJECT,source.scenarioId(),source.versionId(),editCommand(base.editToken(),null));
        var view=service.read(PROJECT,source.scenarioId(),child.versionId());
        var results=race(()->service.save(PROJECT,source.scenarioId(),child.versionId(),editCommand(view.editToken(),titlePlan(view,"First title"))),
                ()->service.save(PROJECT,source.scenarioId(),child.versionId(),editCommand(view.editToken(),titlePlan(view,"Second title"))));
        assertThat(results.stream().filter(StructuredScenarioVersionService.EditView.class::isInstance).count()).isEqualTo(1);
        assertThat(results).contains("SCENARIO_EDIT_STALE");
        var current=service.read(PROJECT,source.scenarioId(),child.versionId());
        var bad=new com.scholarmba.ai.robot.model.RobotPlan("1.0",current.plan().name(),List.of(
                new com.scholarmba.ai.robot.model.RobotStep("Run Process",List.of("command")),current.plan().steps().get(1)));
        assertPreviewCode(()->service.save(PROJECT,source.scenarioId(),child.versionId(),editCommand(current.editToken(),bad)),"STRUCTURED_STEPS_IMMUTABLE");
        for (String unsafe:List.of("${TITLE}","Title  injected","Title\nInjected","Title\tInjected"))
            assertThatThrownBy(()->service.save(PROJECT,source.scenarioId(),child.versionId(),editCommand(current.editToken(),titlePlan(current,unsafe)))).isInstanceOf(RuntimeException.class);
        assertPreviewCode(()->service.read(UUID.randomUUID(),source.scenarioId(),child.versionId()),"PROJECT_PERMISSION_DENIED");
        assertPreviewCode(()->service.read(PROJECT,UUID.randomUUID(),child.versionId()),"SCENARIO_NOT_FOUND");
        assertThatThrownBy(()->jdbc.update("DELETE FROM edupilot_test.test_robot_structured_edit WHERE version_id=?",child.versionId())).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void structuredDerivationAllocatesUniqueNumbersConcurrently() throws Exception {
        var service=editor(); var source=publishedTitleScenario(); var base=service.read(PROJECT,source.scenarioId(),source.versionId());
        var results=race(()->service.derive(PROJECT,source.scenarioId(),source.versionId(),editCommand(base.editToken(),null)),
                ()->service.derive(PROJECT,source.scenarioId(),source.versionId(),editCommand(base.editToken(),null)));
        var a=(DraftScenarioCreationService.DraftReceipt)results.get(0); var b=(DraftScenarioCreationService.DraftReceipt)results.get(1);
        assertThat(Set.of(a.versionNumber(),b.versionNumber())).containsExactlyInAnyOrder(2,3);
    }

    @Test void aDurablePublicationReservationPreventsStructuredEdits() {
        var service=editor(); var source=publishedTitleScenario(); var base=service.read(PROJECT,source.scenarioId(),source.versionId());
        var child=service.derive(PROJECT,source.scenarioId(),source.versionId(),editCommand(base.editToken(),null));
        var edit=service.read(PROJECT,source.scenarioId(),child.versionId());
        var review=business.review(PROJECT,source.scenarioId(),child.versionId());
        var approval=business.validate(PROJECT,source.scenarioId(),child.versionId(),review.contentHash(),UUID.randomUUID().toString());
        sourcePreparation.prepare(PROJECT,source.scenarioId(),child.versionId(),approval.id(),review.contentHash());
        var broken=org.mockito.Mockito.mock(RobotSuiteStorage.class);
        org.mockito.Mockito.when(broken.publishStable(org.mockito.ArgumentMatchers.any()))
                .thenThrow(new com.scholarmba.ai.robot.exception.RobotSuitePublicationException("fixture unavailable storage"));
        var pending=new ScenarioPublicationService(verifier,preparation,new ScenarioPublicationRepository(jdbc,codec),scenarios,
                new RobotFileGenerator(new RobotPlanValidator()),broken,codec,manager);
        assertPreviewCode(()->pending.publish(PROJECT,source.scenarioId(),child.versionId()),"PUBLICATION_RECOVERABLE");
        assertPreviewCode(()->service.save(PROJECT,source.scenarioId(),child.versionId(),editCommand(edit.editToken(),titlePlan(edit,"Eleves | Scholar MBA"))),"SCENARIO_PUBLICATION_RESERVED");
        assertThat(scenarios.findVersionById(PROJECT,child.versionId()).orElseThrow().publicationStatus()).isEqualTo(RobotScenarioVersionPublicationStatus.DRAFT);
        publication.publish(PROJECT,source.scenarioId(),child.versionId()); // Original reservation remains resumable.
    }

    private com.scholarmba.ai.robot.scenario.provenance.ScenarioProvenanceService newOriginReader() {
        return proxy(new com.scholarmba.ai.robot.scenario.provenance.ScenarioProvenanceService(() -> ACTOR,
                (actor, project, permission) -> { if(!PROJECT.equals(project)) throw new PreviewException(403,"PROJECT_PERMISSION_DENIED"); },
                new TestProjectRepository(jdbc),scenarios,preparation,codec,mac,proofs));
    }
    private HumanCatalogPreviewService humanPreviews() {
        return proxy(new HumanCatalogPreviewService(authorization,validation,certifications,codec,mac,evidenceWriter));
    }
    private ScenarioFinalizationService assistant(TestSpecificationAnalysisService ai) {
        return new ScenarioFinalizationService(verifier,validation,scenarios,jdbc,codec,humanPreviews(),previews,ai,manager);
    }
    private ScenarioFinalizationService.View working(ScenarioFinalizationService service) {
        var draft=service.create(PROJECT,new ScenarioFinalizationService.Create(UUID.randomUUID(),"Assistant élèves","Ouvrir la page des élèves puis vérifier le titre",List.of()));
        return service.read(PROJECT,draft.scenarioId(),draft.versionId());
    }
    private ScenarioFinalizationService.Step workingStep(String keyword,String argument,String state) {
        var k=validation.designCatalog(PROJECT).keywords().stream().filter(x->x.name().equals(keyword)).findFirst().orElseThrow();
        return new ScenarioFinalizationService.Step(UUID.randomUUID(),"Étape métier à vérifier",k.id(),argument==null?List.of():List.of(argument),"MANUAL",state,"VALIDATED".equals(state));
    }
    private ScenarioFinalizationService.View saveWork(ScenarioFinalizationService service,ScenarioFinalizationService.View v,List<ScenarioFinalizationService.Step> steps) {
        return service.save(PROJECT,v.scenarioId(),v.versionId(),new ScenarioFinalizationService.Save(v.revision(),v.editToken(),
                new ScenarioFinalizationService.Document(v.document().name(),v.document().description(),steps)));
    }
    @Test void repeatedPreviewStaysOnSameDraftAndRequiresAcceptanceWithoutLosingManualBindings() {
        var ai=org.mockito.Mockito.mock(TestSpecificationAnalysisService.class);var service=assistant(ai);var draft=working(service);
        var manual=workingStep("Verifier le titre de page","Eleves | Scholar MBA","VALIDATED");
        var saved=saveWork(service,draft,List.of(manual));
        long versionCount=jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario_version WHERE scenario_id=?",Long.class,draft.scenarioId());
        var command=new ScenarioFinalizationService.ImportPreview(saved.revision(),saved.editToken(),"Vérifier le titre de la page des élèves après ouverture",
                List.of(new ScenarioFinalizationService.Seed(UUID.randomUUID(),"Titre proposé par IA","Verifier le titre de page",List.of("Incorrect")),
                        new ScenarioFinalizationService.Seed(UUID.randomUUID(),"Rechercher Dupont",null,List.of())));
        var proposal=service.importPreview(PROJECT,draft.scenarioId(),draft.versionId(),command);
        var unchanged=service.read(PROJECT,draft.scenarioId(),draft.versionId());
        assertThat(unchanged.document()).isEqualTo(saved.document());
        assertThat(unchanged.pendingProposal().id()).isEqualTo(proposal.id());
        assertThat(proposal.document().steps().getFirst().arguments()).containsExactly("Eleves | Scholar MBA");
        assertThat(proposal.document().steps().getFirst().state()).isEqualTo("REVALIDATION_REQUIRED");
        assertThat(proposal.document().steps().get(1).keywordId()).isNull();
        var accepted=service.accept(PROJECT,draft.scenarioId(),draft.versionId(),new ScenarioFinalizationService.Accept(saved.revision(),saved.editToken(),proposal.id()));
        assertThat(accepted.document()).isEqualTo(proposal.document());
        assertThat(accepted.pendingProposal()).isNull();
        assertThat(scenarios.findVersionById(PROJECT,draft.versionId()).orElseThrow().businessDescription()).isEqualTo(command.description());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario_version WHERE scenario_id=?",Long.class,draft.scenarioId())).isEqualTo(versionCount);
        assertPreviewCode(()->service.importPreview(PROJECT,draft.scenarioId(),draft.versionId(),command),"FINALIZATION_REVISION_STALE");
        assertPreviewCode(()->service.importPreview(PROJECT,UUID.randomUUID(),draft.versionId(),command),"SCENARIO_NOT_FOUND");
        org.mockito.Mockito.verifyNoInteractions(ai);
    }

    @Test void incompleteWorkCanBeSavedReopenedAndNeverPublished() {
        var ai=org.mockito.Mockito.mock(TestSpecificationAnalysisService.class);var service=assistant(ai);var v=working(service);
        var missing=new ScenarioFinalizationService.Step(UUID.randomUUID(),"Rechercher Dupont",null,List.of(),"AI","UNRESOLVED");
        var saved=saveWork(service,v,List.of(missing));
        assertThat(service.read(PROJECT,v.scenarioId(),v.versionId()).document()).isEqualTo(saved.document());
        assertThatThrownBy(()->service.compile(PROJECT,v.scenarioId(),v.versionId(),new ScenarioFinalizationService.Compile(saved.revision(),saved.editToken())))
                .hasMessage("STEP_1_UNRESOLVED");
        assertThat(preparation.provenance(PROJECT,v.versionId())).isEmpty();
        assertThatThrownBy(()->transactions.execute(t->jdbc.update("UPDATE edupilot_test.test_robot_scenario_version SET publication_status='PUBLISHED' WHERE id=?",v.versionId())))
                .hasMessageContaining("SCENARIO_FINALIZATION_REQUIRED");
        org.mockito.Mockito.verifyNoInteractions(ai);
    }
    @Test void explicitBusinessConfirmationPersistsIndependentlyFromTechnicalResolution() {
        var service=assistant(org.mockito.Mockito.mock(TestSpecificationAnalysisService.class));var v=working(service);
        var businessOnly=new ScenarioFinalizationService.Step(UUID.randomUUID(),"Vérifier que le cours est visible",null,List.of(),"MANUAL","UNRESOLVED",true);
        var saved=saveWork(service,v,List.of(businessOnly));
        var reloaded=service.read(PROJECT,v.scenarioId(),v.versionId());
        assertThat(reloaded.document().steps().getFirst().businessConfirmed()).isTrue();
        assertThat(reloaded.document().steps().getFirst().keywordId()).isNull();
        assertThatThrownBy(()->service.compile(PROJECT,v.scenarioId(),v.versionId(),new ScenarioFinalizationService.Compile(saved.revision(),saved.editToken())))
                .hasMessage("STEP_1_UNRESOLVED");
        assertThat(preparation.provenance(PROJECT,v.versionId())).isEmpty();
        assertThatThrownBy(()->publication.publish(PROJECT,v.scenarioId(),v.versionId())).hasMessage("DETERMINISTIC_PROVENANCE_REQUIRED");
    }
    @Test void changedParametersPersistAsTechnicallyUnresolvedUntilReviewedAgain() {
        var service=assistant(org.mockito.Mockito.mock(TestSpecificationAnalysisService.class));var v=working(service);
        var first=saveWork(service,v,List.of(workingStep("Verifier le titre de page","cours","VALIDATED")));
        assertThat(service.read(PROJECT,v.scenarioId(),v.versionId()).document().steps().getFirst().businessConfirmed()).isTrue();
        var previous=first.document().steps().getFirst();
        var changed=new ScenarioFinalizationService.Step(previous.id(),previous.description(),previous.keywordId(),List.of("Cours"),"MANUAL","VALIDATED",true);
        var savedAgain=saveWork(service,first,List.of(changed));
        var reloaded=service.read(PROJECT,v.scenarioId(),v.versionId()).document().steps().getFirst();
        assertThat(reloaded.state()).isEqualTo("UNRESOLVED");
        assertThat(reloaded.businessConfirmed()).isTrue();
        assertThat(reloaded.arguments()).containsExactly("Cours");
        assertThatThrownBy(()->service.compile(PROJECT,v.scenarioId(),v.versionId(),new ScenarioFinalizationService.Compile(savedAgain.revision(),savedAgain.editToken())))
                .hasMessage("STEP_1_VALIDATION_REQUIRED");
    }
    @Test void humanCatalogCompilationFollowsExistingBusinessPreparationAndPublication() {
        var ai=org.mockito.Mockito.mock(TestSpecificationAnalysisService.class);var service=assistant(ai);var v=working(service);
        var saved=saveWork(service,v,List.of(workingStep("Aller a la page EduPilot","/cours","VALIDATED"),
                workingStep("Verifier le titre de page","cours","VALIDATED")));
        var compiled=service.compile(PROJECT,v.scenarioId(),v.versionId(),new ScenarioFinalizationService.Compile(saved.revision(),saved.editToken()));
        assertThat(compiled.compiled()).isTrue();
        var origin=newOriginReader().read(PROJECT,v.scenarioId(),v.versionId());
        assertThat(origin.robotPlanAssembly().mappingRulesetVersion()).isEqualTo(CatalogPlanAssembly.RULESET);
        assertThat(origin.robotPlanAssembly().plan().steps()).extracting("keyword").containsExactly("Aller a la page EduPilot","Verifier le titre de page");
        assertThat(origin.robotPlanAssembly().plan().steps()).extracting(step -> step.arguments().getFirst()).containsExactly("/cours","cours");
        var review=business.review(PROJECT,v.scenarioId(),v.versionId());
        var approval=business.validate(PROJECT,v.scenarioId(),v.versionId(),review.contentHash(),UUID.randomUUID().toString());
        sourcePreparation.prepare(PROJECT,v.scenarioId(),v.versionId(),approval.id(),review.contentHash());
        var published=publication.publish(PROJECT,v.scenarioId(),v.versionId());
        assertThat(published.robotSource()).contains("Verifier le titre de page    cours");
        var executable=transactions.execute(t->verifier.verifyPublished(PROJECT,v.scenarioId(),v.versionId()));
        assertThat(executable).isNotNull();
        var edit=editor();var base=edit.read(PROJECT,v.scenarioId(),v.versionId());
        var derived=edit.derive(PROJECT,v.scenarioId(),v.versionId(),new StructuredScenarioVersionService.Command(base.editToken(),UUID.randomUUID().toString(),null));
        assertThat(derived.versionNumber()).isEqualTo(2);
        assertThat(scenarios.findVersionById(PROJECT,derived.versionId()).orElseThrow().robotPlanJson()).isEqualTo(published.robotPlanJson());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_business_validation WHERE version_id=?",Integer.class,derived.versionId())).isZero();
        assertThatThrownBy(()->saveWork(service,compiled,compiled.document().steps())).hasMessage("SCENARIO_VERSION_NOT_DRAFT");
        org.mockito.Mockito.verifyNoInteractions(ai);
    }

    @Test void compiledHistoricalDraftWithMissingProofCanBeExplicitlyRecompiledWithFreshEvidence() {
        var ai=org.mockito.Mockito.mock(TestSpecificationAnalysisService.class);var service=assistant(ai);var v=working(service);
        var saved=saveWork(service,v,List.of(workingStep("Aller a la page EduPilot","/cours","VALIDATED"),
                workingStep("Verifier le titre de page","Cours","VALIDATED")));
        var compiled=service.compile(PROJECT,v.scenarioId(),v.versionId(),new ScenarioFinalizationService.Compile(saved.revision(),saved.editToken()));
        var oldProof=preparation.provenance(PROJECT,v.versionId()).orElseThrow();
        transactions.executeWithoutResult(t->jdbc.update("DELETE FROM edupilot_test.test_robot_scenario_provenance WHERE project_id=? AND version_id=?",PROJECT,v.versionId()));
        assertThatThrownBy(()->business.review(PROJECT,v.scenarioId(),v.versionId())).hasMessage("DETERMINISTIC_PROVENANCE_REQUIRED");

        var recompiled=service.compile(PROJECT,v.scenarioId(),v.versionId(),new ScenarioFinalizationService.Compile(compiled.revision(),compiled.editToken()));
        var newProof=preparation.provenance(PROJECT,v.versionId()).orElseThrow();
        assertThat(recompiled.compiled()).isTrue();
        assertThat(newProof.previewId()).isNotEqualTo(oldProof.previewId());
        assertThat(newOriginReader().read(PROJECT,v.scenarioId(),v.versionId()).kind())
                .isEqualTo(com.scholarmba.ai.robot.scenario.provenance.ScenarioProvenanceService.Kind.DETERMINISTIC);
        org.mockito.Mockito.verifyNoInteractions(ai);
    }
    @Test void editingCompiledWorkArchivesProofAndMakesOldApprovalUnusable() {
        var service=assistant(org.mockito.Mockito.mock(TestSpecificationAnalysisService.class));var v=working(service);
        var saved=saveWork(service,v,List.of(workingStep("Verifier le titre de page","élèves","VALIDATED")));
        var compiled=service.compile(PROJECT,v.scenarioId(),v.versionId(),new ScenarioFinalizationService.Compile(saved.revision(),saved.editToken()));
        var review=business.review(PROJECT,v.scenarioId(),v.versionId());
        var approval=business.validate(PROJECT,v.scenarioId(),v.versionId(),review.contentHash(),UUID.randomUUID().toString());
        sourcePreparation.prepare(PROJECT,v.scenarioId(),v.versionId(),approval.id(),review.contentHash());
        var changed=saveWork(service,compiled,List.of(workingStep("Verifier le titre de page","Eleves | Scholar MBA","UNRESOLVED")));
        assertThat(changed.compiled()).isFalse();
        assertThat(newOriginReader().read(PROJECT,v.scenarioId(),v.versionId()).kind()).isEqualTo(com.scholarmba.ai.robot.scenario.provenance.ScenarioProvenanceService.Kind.HISTORICAL);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_finalization_history WHERE version_id=? AND previous_preview_id IS NOT NULL",Integer.class,v.versionId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_business_validation WHERE version_id=?",Integer.class,v.versionId())).isEqualTo(1);
        assertThatThrownBy(()->sourcePreparation.prepare(PROJECT,v.scenarioId(),v.versionId(),approval.id(),review.contentHash())).isInstanceOf(PreviewException.class);
    }
    @Test void assistantRejectsStaleRevisionsForeignScopeAndInvalidSignatures() {
        var service=assistant(org.mockito.Mockito.mock(TestSpecificationAnalysisService.class));var v=working(service);
        var saved=saveWork(service,v,List.of());
        assertThatThrownBy(()->service.propose(PROJECT,v.scenarioId(),v.versionId(),new ScenarioFinalizationService.ProposalRequest(saved.revision(),saved.editToken(),null))).hasMessage("FINALIZATION_REQUEST_INVALID");
        assertThatThrownBy(()->saveWork(service,v,List.of())).hasMessage("FINALIZATION_REVISION_STALE");
        assertThatThrownBy(()->service.read(UUID.randomUUID(),v.scenarioId(),v.versionId())).hasMessage("PROJECT_PERMISSION_DENIED");
        assertThatThrownBy(()->service.read(PROJECT,UUID.randomUUID(),v.versionId())).isInstanceOf(PreviewException.class);
        assertThatThrownBy(()->saveWork(service,saved,List.of(workingStep("Aller a la page EduPilot","/unauthorized","VALIDATED"))))
                .hasMessage("STEP_1_ARGUMENTS_INVALID");
        var foreign=new ScenarioFinalizationService.Step(UUID.randomUUID(),"Autre catalogue",UUID.randomUUID(),List.of(),"MANUAL","UNRESOLVED");
        assertThatThrownBy(()->saveWork(service,saved,List.of(foreign))).hasMessage("FINALIZATION_KEYWORD_NOT_AUTHORIZED");
    }
    @Test void unavailableAiNeverAltersPersistedFrenchDescriptionOrSteps() {
        var ai=org.mockito.Mockito.mock(TestSpecificationAnalysisService.class);var service=assistant(ai);var v=working(service);
        org.mockito.Mockito.when(ai.analyzeWithEvidence(org.mockito.ArgumentMatchers.eq(PROJECT),org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new com.scholarmba.ai.robot.exception.OllamaUnavailableException("simulated unavailable",null));
        assertThatThrownBy(()->service.propose(PROJECT,v.scenarioId(),v.versionId(),new ScenarioFinalizationService.ProposalRequest(v.revision(),v.editToken(),"ALL")))
                .isInstanceOf(com.scholarmba.ai.robot.exception.OllamaUnavailableException.class);
        assertThat(service.read(PROJECT,v.scenarioId(),v.versionId()).document()).isEqualTo(v.document());
    }
    @ParameterizedTest @ValueSource(booleans={true,false})
    void completeOrPartialAiIsAProposalAndAcceptingItKeepsValidatedManualSteps(boolean complete) {
        var ai=org.mockito.Mockito.mock(TestSpecificationAnalysisService.class);var service=assistant(ai);var v=working(service);
        var locked=workingStep("Aller a la page EduPilot","/eleves","VALIDATED");
        var missing=new ScenarioFinalizationService.Step(UUID.randomUUID(),"Vérifier le titre élèves",null,List.of(),"AI","UNRESOLVED");
        var saved=saveWork(service,v,List.of(locked,missing));
        var specification=new BusinessTestSpecification("Titre",List.of(),List.of(new BusinessTestStep("Vérifier le titre",List.of("Eleves | Scholar MBA"),null,"Verifier le titre de page")),List.of(),List.of(),List.of(),List.of(),List.of());
        var response=new TestSpecificationResponse(PROJECT,5,specification,List.of(),List.of(),complete);
        org.mockito.Mockito.when(ai.analyzeWithEvidence(org.mockito.ArgumentMatchers.eq(PROJECT),org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(new TestSpecificationAnalysisService.AnalysisEvidence(response,"simulated",null,null,validation.designCatalog(PROJECT)));
        var proposal=service.propose(PROJECT,v.scenarioId(),v.versionId(),new ScenarioFinalizationService.ProposalRequest(saved.revision(),saved.editToken(),"MISSING"));
        assertThat(service.read(PROJECT,v.scenarioId(),v.versionId()).document()).isEqualTo(saved.document());
        org.mockito.Mockito.verify(ai).analyzeWithEvidence(org.mockito.ArgumentMatchers.eq(PROJECT),org.mockito.ArgumentMatchers.argThat(
                request->request.contains(saved.document().description()) && request.contains("Aller a la page EduPilot") && request.contains(missing.description())));
        var accepted=service.accept(PROJECT,v.scenarioId(),v.versionId(),new ScenarioFinalizationService.Accept(saved.revision(),saved.editToken(),proposal.id()));
        assertThat(accepted.document().steps().getFirst()).isEqualTo(saved.document().steps().getFirst());
        assertThat(accepted.document().steps().get(1).arguments()).containsExactly("Eleves | Scholar MBA");
        assertThat(accepted.document().steps().get(1).state()).isEqualTo("UNRESOLVED");
        assertThatThrownBy(()->service.accept(PROJECT,v.scenarioId(),v.versionId(),new ScenarioFinalizationService.Accept(saved.revision(),saved.editToken(),proposal.id())))
                .hasMessage("FINALIZATION_REVISION_STALE");
    }

    @Test void concurrentWorkingEditsHaveOneWinnerAndNeverOverwriteTheOtherRevision() throws Exception {
        var service=assistant(org.mockito.Mockito.mock(TestSpecificationAnalysisService.class));var v=working(service);
        var a=List.of(workingStep("Verifier le titre de page","Titre A","UNRESOLVED"));
        var b=List.of(workingStep("Verifier le titre de page","Titre B","UNRESOLVED"));
        var results=race(()->saveWork(service,v,a),()->saveWork(service,v,b));
        assertThat(results.stream().filter(ScenarioFinalizationService.View.class::isInstance).count()).isEqualTo(1);
        assertThat(results).contains("FINALIZATION_REVISION_STALE");
        assertThat(service.read(PROJECT,v.scenarioId(),v.versionId()).revision()).isEqualTo(v.revision()+1);
    }
    @Test void creatingWorkingDraftIsIdempotentAndImportedMappingsAreAlwaysUnvalidated() {
        var service=assistant(org.mockito.Mockito.mock(TestSpecificationAnalysisService.class));
        var command=new ScenarioFinalizationService.Create(UUID.randomUUID(),"Importer une proposition","Ouvrir la page des élèves puis vérifier son titre",
                List.of(new ScenarioFinalizationService.Seed(UUID.randomUUID(),"Ouvrir élèves","Aller a la page EduPilot",List.of("/eleves"))));
        var first=service.create(PROJECT,command);assertThat(service.create(PROJECT,command)).isEqualTo(first);
        var work=service.read(PROJECT,first.scenarioId(),first.versionId());
        assertThat(work.document().steps().getFirst().state()).isEqualTo("UNRESOLVED");
        assertThat(work.document().steps().getFirst().keywordId()).isNotNull();
    }
    @Test void anExistingGeneratedDraftResumesInPlaceAndOldProofRemainsArchived() {
        var draft=oldCreation.create(PROJECT,new DeterministicDraftRequest(preview(),"Existing AI compatible draft","Ouvrir et vérifier le shell EduPilot"));
        var old=transactions.execute(t->preparation.provenance(PROJECT,draft.versionId()).orElseThrow());
        var service=assistant(org.mockito.Mockito.mock(TestSpecificationAnalysisService.class));
        var work=service.read(PROJECT,draft.scenarioId(),draft.versionId());
        assertThat(work.revision()).isZero();assertThat(work.document().steps()).hasSize(1);
        var saved=saveWork(service,work,List.of(workingStep("Verifier le shell EduPilot",null,"VALIDATED")));
        service.compile(PROJECT,draft.scenarioId(),draft.versionId(),new ScenarioFinalizationService.Compile(saved.revision(),saved.editToken()));
        var after=transactions.execute(t->preparation.provenance(PROJECT,draft.versionId()).orElseThrow());
        assertThat(after.previewId()).isNotEqualTo(old.previewId());
        assertThat(scenarios.listVersions(PROJECT,draft.scenarioId())).hasSize(1);
        var archived=transactions.execute(t->previews.lock(PROJECT,old.previewId()).orElseThrow());
        assertThat(archived.evidence()).isEqualTo(old.evidenceJson());
    }
    @Test void changedCatalogueRejectsStaleDocumentEvenWithoutARevisionChange() {
        var service=assistant(org.mockito.Mockito.mock(TestSpecificationAnalysisService.class));var v=working(service);
        transactions.execute(t->{t.setRollbackOnly();
            jdbc.update("UPDATE edupilot_test.test_robot_keyword SET business_description='Catalogue modifié' WHERE project_id=?",PROJECT);
            assertThatThrownBy(()->saveWork(service,v,List.of())).hasMessage("FINALIZATION_REVISION_STALE");return null;
        });
    }

}
