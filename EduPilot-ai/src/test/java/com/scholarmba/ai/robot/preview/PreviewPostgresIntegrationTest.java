package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotCatalogAdminWriteRepository;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import com.scholarmba.ai.robot.specification.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Phase 6.3.5-B: explicit opt-in, always an isolated container, never an application datasource. */
@EnabledIfSystemProperty(named = "edupilot.phase635b", matches = "true")
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PreviewPostgresIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("preview_isolated_test").withUsername("preview_test").withPassword("preview_test");
    JdbcTemplate jdbc;
    TransactionTemplate transaction;
    RobotPlanPreviewRepository previews;
    RobotScenarioPersistenceRepository scenarios;
    DraftScenarioCreationService service;
    UUID historicalVersion;

    @BeforeAll void migrateIsolatedDatabaseOnly() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .locations("classpath:db/test-platform").target("8").load().migrate();
        jdbc = new JdbcTemplate(source);
        scenarios = new RobotScenarioPersistenceRepository(jdbc);
        var historical = scenarios.createScenario(UUID.randomUUID(), PROJECT, "Historical", null);
        historicalVersion = scenarios.createVersion(UUID.randomUUID(), historical.id(), PROJECT, 1, "Historical description",
                "{}", "historical source", "a".repeat(64), 1).id();
        Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .locations("classpath:db/test-platform").load().migrate();
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        previews = spy(new RobotPlanPreviewRepository(jdbc));
        var projects = mock(TestProjectRepository.class);
        when(projects.findById(PROJECT)).thenReturn(Optional.of(new TestProject(PROJECT, "test", "Test", null,
                "ANGULAR_SPRING", true, true, 1, 1, Instant.EPOCH, Instant.EPOCH)));
        var catalogs = mock(ProjectRobotCatalogService.class);
        when(catalogs.loadRequiredForGeneration(PROJECT)).thenReturn(CATALOG);
        var validation = new PreviewValidationService(new RobotCatalogAdminWriteRepository(jdbc), previews, projects, catalogs,
                new BusinessUnderstandingValidator(), new BusinessToRobotMappingService(),
                new DeterministicRobotPlanAssembler(new RobotCapabilityRegistry(), new RobotPlanValidator()), CODEC);
        service = new DraftScenarioCreationService(() -> ACTOR, (actor, project, permission) -> {
            if (!ACTOR.equals(actor) || !PROJECT.equals(project)) throw new PreviewException(403, "denied");
        }, validation, previews, scenarios, CODEC);
    }
    PreviewEvidence insert() { var e = evidence(); previews.insert(e, CODEC.encode(e), CODEC.hash(e)); return e; }
    DraftScenarioCreationService.DraftReceipt create(PreviewEvidence e) { return service.create(PROJECT, e.id(), "Nom", "Description"); }
    int count(String table) { return jdbc.queryForObject("SELECT count(*) FROM edupilot_test." + table, Integer.class); }

    @Test void migrationPreservesHistoricalDraftAndAllowsNewSourceFreeDraftButNotPublication() {
        assertThat(scenarios.findVersionById(PROJECT, historicalVersion).orElseThrow().robotSource()).isEqualTo("historical source");
        var e = insert(); var receipt = transaction.execute(status -> create(e));
        var version = scenarios.findVersionById(PROJECT, receipt.versionId()).orElseThrow();
        assertThat(version.robotSource()).isNull(); assertThat(version.robotSourceSha256()).isNull();
        assertThatThrownBy(() -> scenarios.markPublished(PROJECT, version.id(), "test.robot", Instant.now())).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE edupilot_test.test_robot_scenario_version SET robot_source_sha256 = ? WHERE id = ?",
                "a".repeat(64), version.id())).isInstanceOf(DataAccessException.class);
        assertThat(transaction.<DraftScenarioCreationService.DraftReceipt>execute(status -> create(e))).isEqualTo(receipt);
    }
    @Test void failureAfterConsumptionRollsBackScenarioVersionProvenanceAndConsumption() {
        var e = insert(); int scenarioCount = count("test_robot_scenario"); int versionCount = count("test_robot_scenario_version");
        int provenanceCount = count("test_robot_scenario_provenance");
        assertThatThrownBy(() -> transaction.execute(status -> { create(e); throw new IllegalStateException("rollback"); })).hasMessage("rollback");
        assertThat(count("test_robot_scenario")).isEqualTo(scenarioCount);
        assertThat(count("test_robot_scenario_version")).isEqualTo(versionCount);
        assertThat(count("test_robot_scenario_provenance")).isEqualTo(provenanceCount);
        assertThat(transaction.<Instant>execute(status -> previews.lock(PROJECT, e.id()).orElseThrow().consumedAt())).isNull();
        assertThat(transaction.<DraftScenarioCreationService.DraftReceipt>execute(status -> create(e))).isNotNull();
    }
    @Test void failureBetweenInsertsAndConsumptionRollsBackEverything() {
        var e = insert(); int before = count("test_robot_scenario");
        doThrow(new IllegalStateException("consume failure")).when(previews).consume(eq(PROJECT), eq(e.id()), anyString(), any(), any());
        assertThatThrownBy(() -> transaction.execute(status -> create(e))).hasMessage("consume failure");
        assertThat(count("test_robot_scenario")).isEqualTo(before);
        assertThat(transaction.<Instant>execute(status -> previews.lock(PROJECT, e.id()).orElseThrow().consumedAt())).isNull();
    }
    @Test void concurrentConsumptionWaitsForCommitAndReturnsExactlyOneDraft() throws Exception {
        var e = insert(); int before = count("test_robot_scenario");
        var firstCreated = new CountDownLatch(1); var releaseCommit = new CountDownLatch(1); var secondStarted = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> transaction.execute(status -> {
                var receipt = create(e); firstCreated.countDown();
                try { if (!releaseCommit.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("commit timeout"); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException(ex); }
                return receipt;
            }));
            try {
                assertThat(firstCreated.await(10, TimeUnit.SECONDS)).isTrue();
                var second = pool.submit(() -> { secondStarted.countDown(); return transaction.execute(status -> create(e)); });
                assertThat(secondStarted.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> second.get(250, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                releaseCommit.countDown();
                assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(first.get(10, TimeUnit.SECONDS));
                assertThat(count("test_robot_scenario")).isEqualTo(before + 1);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario_provenance WHERE preview_id = ?", Integer.class, e.id())).isEqualTo(1);
            } finally { releaseCommit.countDown(); }
        }
    }
    @Test void resourceProofUpdateWaitsForPreviewResourceLocks() throws Exception {
        var e = insert(); var locked = new CountDownLatch(1); var release = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var reader = pool.submit(() -> transaction.execute(status -> {
                new RobotCatalogAdminWriteRepository(jdbc).lockProjectVersion(PROJECT); previews.lockResources(PROJECT); locked.countDown();
                try { if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("lock timeout"); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException(ex); }
                return true;
            }));
            try {
                assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
                var writer = pool.submit(() -> jdbc.update("UPDATE edupilot_test.robot_resource SET updated_at = updated_at WHERE id IN (SELECT resource_id FROM edupilot_test.test_project_robot_resource WHERE project_id = ? AND active = TRUE)", PROJECT));
                assertThatThrownBy(() -> writer.get(250, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                release.countDown(); writer.get(10, TimeUnit.SECONDS); reader.get(10, TimeUnit.SECONDS);
            } finally { release.countDown(); }
        }
    }
}
