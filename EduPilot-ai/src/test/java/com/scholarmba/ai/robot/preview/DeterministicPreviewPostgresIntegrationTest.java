package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.catalog.certification.CertificationRepository;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.scenario.persistence.RobotScenarioPersistenceRepository;
import com.scholarmba.ai.robot.scenario.persistence.RobotScenarioVersionPublicationStatus;
import com.scholarmba.ai.robot.scenario.preparation.DeterministicScenarioVerifier;
import com.scholarmba.ai.robot.scenario.preparation.ScenarioBusinessValidationService;
import com.scholarmba.ai.robot.scenario.preparation.ScenarioPreparationRepository;
import com.scholarmba.ai.robot.scenario.provenance.ScenarioProvenanceService;
import com.scholarmba.ai.robot.specification.BusinessCapabilityType;
import com.scholarmba.ai.robot.specification.DeterministicRobotPlanAssembler;
import com.scholarmba.ai.robot.specification.DeterministicScenarioDefinition;
import com.scholarmba.ai.robot.specification.DeterministicScenarioMappingService;
import com.scholarmba.ai.robot.specification.RobotCapabilityRegistry;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Runs only against an isolated disposable PostgreSQL container when explicitly enabled. */
@EnabledIfSystemProperty(named = "edupilot.p35", matches = "true")
@Testcontainers
class DeterministicPreviewPostgresIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("deterministic_preview_isolated")
            .withUsername("preview_test")
            .withPassword("preview_test")
            .withTmpFs(Map.of("/var/lib/postgresql/data", "rw,size=512m"));

    static final ProjectRobotCatalogSnapshot CATALOG = RobotTestFixtures.catalogSnapshot();
    static final UUID PROJECT = CATALOG.projectId();
    static final ActorIdentity ACTOR = new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.SIMULATED);
    static final String KEY = "deterministic-preview-integration-key-with-at-least-32-bytes";
    static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    static JdbcTemplate jdbc;
    static DeterministicPreviewCodec proofCodec;
    static RobotPlanPreviewRepository reader;
    static DeterministicPreviewRepository writer;
    static DeterministicPreviewProofVerifier verifier;
    static PreviewCodec codec;
    static CertificationRepository certifications;
    static PreviewValidationService validation;
    static RobotPlanPreviewService authorization;
    static RobotScenarioPersistenceRepository scenarios;
    static DeterministicPreviewSemanticValidator semantic;
    static TransactionTemplate transactions;
    static DataSourceTransactionManager transactionManager;

    @BeforeAll static void migrateOnlyDisposableDatabase() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .locations("classpath:db/test-platform").load().migrate();
        jdbc = new JdbcTemplate(source);
        proofCodec = new DeterministicPreviewCodec(JSON, "integration-v1", KEY);
        codec = new PreviewCodec(JSON);
        reader = new RobotPlanPreviewRepository(jdbc);
        writer = new DeterministicPreviewRepository(jdbc);
        verifier = new DeterministicPreviewProofVerifier(proofCodec);
        certifications = new CertificationRepository(jdbc);
        validation = mock(PreviewValidationService.class);
        when(validation.catalog(PROJECT)).thenReturn(CATALOG);
        authorization = mock(RobotPlanPreviewService.class);
        when(authorization.authorize(PROJECT)).thenReturn(ACTOR);
        var registry = new RobotCapabilityRegistry();
        var mapper = new DeterministicScenarioMappingService(registry, new RobotPlanValidator());
        var assembler = new DeterministicRobotPlanAssembler(registry, new RobotPlanValidator());
        semantic = new DeterministicPreviewSemanticValidator(mapper, assembler, certifications, codec);
        scenarios = new RobotScenarioPersistenceRepository(jdbc);
        transactionManager = new DataSourceTransactionManager(source);
        transactions = new TransactionTemplate(transactionManager);
    }

    @Test void persistsAuthenticatedDeterministicEvidenceInExistingPreviewStore() {
        var step = new DeterministicScenarioDefinition.Step(BusinessCapabilityType.SHELL_VERIFICATION, Map.of());
        var definition = new DeterministicScenarioDefinition("Vérifier le shell", List.of(step));
        var registry = new RobotCapabilityRegistry();
        var mapping = new DeterministicScenarioMappingService(registry, new RobotPlanValidator()).map(definition, CATALOG);
        var assembly = new DeterministicRobotPlanAssembler(registry, new RobotPlanValidator())
                .assemble(definition, mapping, CATALOG);
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var evidence = new DeterministicPreviewEvidence(1, UUID.randomUUID(), PROJECT, ACTOR, "DETERMINISTIC",
                now, now.plus(10, ChronoUnit.MINUTES), definition.name(), null, definition.steps(),
                CATALOG.configurationVersion(), new PreviewCodec(JSON).hash(CATALOG), "b".repeat(64),
                "a".repeat(64), now, now.plus(1, ChronoUnit.HOURS), mapping.registryVersion(),
                mapping.mappingRulesetVersion(), proofCodec.keyId(), mapping, assembly);
        String payload = proofCodec.encode(evidence);
        String mac = proofCodec.authenticate(evidence);

        writer.insert(evidence, payload, mac);
        var row = reader.lock(PROJECT, evidence.id()).orElseThrow();
        var verified = verifier.verify(row, PROJECT, ACTOR, Instant.now());

        assertThat(verified).isEqualTo(evidence);
        assertThat(row.consumedAt()).isNull();
        assertThat(row.requestHash()).isNull();
        assertThat(jdbc.queryForObject("SELECT evidence->>'generationMode' FROM edupilot_test.test_robot_plan_preview WHERE id = ?",
                String.class, evidence.id())).isEqualTo("DETERMINISTIC");
        assertThat(reader.lock(UUID.randomUUID(), evidence.id())).isEmpty();
    }

    @Test void createsVersionedDraftAndSameRequestRetryReturnsSameReceipt() {
        certify();
        var evidence = storedProof();
        var receipt = draftService(writer).create(PROJECT, draftRequest(evidence));
        var retry = draftService(writer).create(PROJECT, draftRequest(evidence));
        assertThat(retry).isEqualTo(receipt);
        var version = scenarios.findVersionById(PROJECT, receipt.versionId()).orElseThrow();
        assertThat(version.publicationStatus()).isEqualTo(RobotScenarioVersionPublicationStatus.DRAFT);
        assertThat(version.robotSource()).isNull();
        assertThat(version.robotSourceSha256()).isNull();
        assertThat(reader.lock(PROJECT, evidence.id()).orElseThrow().consumedAt()).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario WHERE id = ?",
                Integer.class, receipt.scenarioId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario_version WHERE id = ?",
                Integer.class, receipt.versionId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario_provenance WHERE preview_id = ?",
                Integer.class, evidence.id())).isEqualTo(1);

        var provenance = new ScenarioProvenanceService(() -> ACTOR, (actor, project, permission) -> { },
                new TestProjectRepository(jdbc), scenarios, new ScenarioPreparationRepository(jdbc), codec,
                proofCodec, verifier).read(PROJECT, receipt.scenarioId(), receipt.versionId());
        assertThat(provenance.generationMode()).isEqualTo("DETERMINISTIC");
        assertThat(provenance.robotPlanAssembly()).isEqualTo(evidence.assembly());
        var draftVerifier = new DeterministicScenarioVerifier(() -> ACTOR, (actor, project, permission) -> { },
                new ScenarioPreparationRepository(jdbc), scenarios, validation, codec, proofCodec, verifier, semantic);
        var review = new ScenarioBusinessValidationService(draftVerifier, new ScenarioPreparationRepository(jdbc), codec)
                .review(PROJECT, receipt.scenarioId(), receipt.versionId());
        assertThat(review.generationMode()).isEqualTo("DETERMINISTIC");
        assertThat(review.plan()).isEqualTo(evidence.assembly().plan());
        assertThat(review.deterministicProvenance()).isEqualTo(evidence);
    }

    @Test void concurrentRequestsCreateOnlyOneDraftAndReturnOneReceipt() throws Exception {
        certify();
        var evidence = storedProof();
        var service = draftService(writer);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var start = new java.util.concurrent.CountDownLatch(1);
            var first = pool.submit(() -> { start.await(); return service.create(PROJECT, draftRequest(evidence)); });
            var second = pool.submit(() -> { start.await(); return service.create(PROJECT, draftRequest(evidence)); });
            start.countDown();
            var a = first.get(20, java.util.concurrent.TimeUnit.SECONDS);
            var b = second.get(20, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(a).isEqualTo(b);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario WHERE id = ?",
                    Integer.class, a.scenarioId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario_version WHERE scenario_id = ?",
                    Integer.class, a.scenarioId())).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void failureBeforeConsumeRollsBackScenarioVersionAndProvenance() {
        certify();
        var evidence = storedProof();
        var beforeScenarios = count("test_robot_scenario");
        var beforeVersions = count("test_robot_scenario_version");
        var failing = org.mockito.Mockito.spy(writer);
        org.mockito.Mockito.doThrow(new IllegalStateException("provenance persistence failure"))
                .when(failing).provenance(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
        assertThatThrownBy(() -> draftService(failing).create(PROJECT, draftRequest(evidence)))
                .hasMessage("provenance persistence failure");
        assertThat(count("test_robot_scenario")).isEqualTo(beforeScenarios);
        assertThat(count("test_robot_scenario_version")).isEqualTo(beforeVersions);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario_provenance WHERE preview_id = ?",
                Integer.class, evidence.id())).isZero();
        assertThat(reader.lock(PROJECT, evidence.id()).orElseThrow().consumedAt()).isNull();
    }

    @Test void differentRetryCannotCreateASecondDraft() {
        certify();
        var evidence = storedProof();
        var service = draftService(writer);
        var initial = draftRequest(evidence);
        service.create(PROJECT, initial);
        var changed = new DeterministicDraftRequest(evidence.id(), "Other name", initial.businessDescription());
        assertThatThrownBy(() -> service.create(PROJECT, changed)).hasMessage("PREVIEW_ALREADY_CONSUMED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario_version WHERE scenario_id = ?",
                Integer.class, jdbc.queryForObject("SELECT scenario_id FROM edupilot_test.test_robot_plan_preview WHERE id = ?",
                        UUID.class, evidence.id()))).isEqualTo(1);
    }

    static DeterministicDraftScenarioCreationService draftService(DeterministicPreviewRepository provenanceRepository) {
        var target = new DeterministicDraftScenarioCreationService(authorization, validation, reader,
                provenanceRepository, scenarios, verifier, semantic, codec);
        var factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        return (DeterministicDraftScenarioCreationService) factory.getProxy();
    }

    static DeterministicDraftRequest draftRequest(DeterministicPreviewEvidence evidence) {
        return new DeterministicDraftRequest(evidence.id(), evidence.scenarioName(),
                evidence.businessDescription() == null ? "Description validée" : evidence.businessDescription());
    }

    static DeterministicPreviewEvidence storedProof() {
        var step = new DeterministicScenarioDefinition.Step(BusinessCapabilityType.SHELL_VERIFICATION, Map.of());
        var definition = new DeterministicScenarioDefinition("Vérifier le shell", List.of(step));
        var registry = new RobotCapabilityRegistry();
        var mapping = new DeterministicScenarioMappingService(registry, new RobotPlanValidator()).map(definition, CATALOG);
        var assembly = new DeterministicRobotPlanAssembler(registry, new RobotPlanValidator())
                .assemble(definition, mapping, CATALOG);
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var certification = certifications.findCurrent(PROJECT, CATALOG.configurationVersion()).orElseThrow();
        var evidence = new DeterministicPreviewEvidence(1, UUID.randomUUID(), PROJECT, ACTOR, "DETERMINISTIC",
                now, now.plus(10, ChronoUnit.MINUTES), definition.name(), "Description validée", definition.steps(),
                CATALOG.configurationVersion(), codec.hash(CATALOG), certification.manifestHash(),
                certification.attestationHash(), certification.verifiedAt(), certification.expiresAt(),
                mapping.registryVersion(), mapping.mappingRulesetVersion(),
                proofCodec.keyId(), mapping, assembly);
        writer.insert(evidence, proofCodec.encode(evidence), proofCodec.authenticate(evidence));
        return evidence;
    }

    static void certify() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        jdbc.update("DELETE FROM edupilot_test.test_project_robot_resource_certification WHERE project_id = ?", PROJECT);
        certifications.insert(UUID.randomUUID(), PROJECT, CATALOG.configurationVersion(), "b".repeat(64),
                "test-runner", "test-verifier", "sha256:" + "c".repeat(64), "test-key", now,
                now.plus(1, ChronoUnit.HOURS), UUID.randomUUID().toString(), "a".repeat(64), "signature", "{}");
    }

    int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM edupilot_test." + table, Integer.class);
    }
}
