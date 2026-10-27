package com.scholarmba.ai.robot.scenario.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Test-platform Flyway migrations and persistence constraints run only on disposable PostgreSQL. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RobotScenarioPersistenceRepositoryPostgresIntegrationTest {
    private static final UUID PROJECT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID ENVIRONMENT = UUID.fromString("00000000-0000-0000-0000-000000000101");
    private static final String HASH = "a".repeat(64);

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("edupilot_scenario_test").withUsername("scenario_test").withPassword("scenario_test");

    private JdbcTemplate jdbc;
    private RobotScenarioPersistenceRepository repository;
    private TransactionTemplate transaction;

    @BeforeAll
    void migrateIsolatedDatabase() {
        DataSource source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .createSchemas(true).locations("classpath:db/test-platform").load().migrate();
        jdbc = new JdbcTemplate(source);
        repository = new RobotScenarioPersistenceRepository(jdbc);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
    }

    @Test
    void createsScenarioAndKeepsHistoricalVersions() {
        StoredRobotScenario scenario = scenario("Historique cours");
        StoredRobotScenarioVersion v1 = version(scenario, 1);
        StoredRobotScenarioVersion v2 = version(scenario, 2);

        assertThat(repository.listScenarios(PROJECT)).extracting(StoredRobotScenario::id).contains(scenario.id());
        assertThat(repository.findVersion(PROJECT, scenario.id(), 1)).contains(v1);
        assertThat(repository.findVersion(PROJECT, scenario.id(), 2)).contains(v2);
    }

    @Test
    void allocatesNextVersionWhileHoldingScenarioLock() {
        StoredRobotScenario scenario = scenario("Allocation atomique");
        StoredRobotScenarioVersion first = transaction.execute(status -> repository.createNextVersion(UUID.randomUUID(),
                scenario.id(), PROJECT, "Version un", "{\"steps\":[]}", "*** Test Cases ***\nOne\n    No Operation\n",
                HASH, 3L));
        StoredRobotScenarioVersion second = transaction.execute(status -> repository.createNextVersion(UUID.randomUUID(),
                scenario.id(), PROJECT, "Version deux", "{\"steps\":[]}", "*** Test Cases ***\nTwo\n    No Operation\n",
                HASH, 3L));
        assertThat(first.versionNumber()).isEqualTo(1);
        assertThat(second.versionNumber()).isEqualTo(2);
    }

    @Test
    void publishedVersionCannotBeOverwrittenAndPublicationIsOneWay() {
        StoredRobotScenario scenario = scenario("Immutabilite");
        StoredRobotScenarioVersion draft = version(scenario, 1);
        StoredRobotScenarioVersion published = repository.markPublished(PROJECT, draft.id(),
                "suites/" + draft.id() + ".robot", Instant.parse("2026-10-17T12:00:00Z")).orElseThrow();

        assertThat(published.publicationStatus()).isEqualTo(RobotScenarioVersionPublicationStatus.PUBLISHED);
        assertThat(repository.markPublished(PROJECT, draft.id(), "other.robot", Instant.now())).isEmpty();
        assertThatThrownBy(() -> jdbc.update("""
                UPDATE edupilot_test.test_robot_scenario_version SET robot_source = 'modified' WHERE id = ?
                """, draft.id())).isInstanceOf(DataAccessException.class);
    }

    @Test
    void rejectsVersionNumberConflictAndCrossProjectOrEnvironmentReferences() {
        StoredRobotScenario scenario = scenario("Contraintes");
        version(scenario, 1);
        assertThatThrownBy(() -> version(scenario, 1)).isInstanceOf(DataIntegrityViolationException.class);

        UUID otherProject = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO edupilot_test.test_project
                    (id, technical_key, name, application_type, active, robot_configured)
                VALUES (?, ?, 'Other', 'ANGULAR_SPRING', TRUE, FALSE)
                """, otherProject, "other-" + otherProject.toString().substring(0, 8));
        assertThatThrownBy(() -> repository.createExecution(UUID.randomUUID(),
                repository.findVersion(PROJECT, scenario.id(), 1).orElseThrow().id(), otherProject, ENVIRONMENT,
                UUID.randomUUID(), Instant.parse("2026-10-17T12:00:00Z")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void persistsExecutionHistoryReportsAndRejectsInvalidTransitions() {
        StoredRobotScenario scenario = scenario("Execution");
        StoredRobotScenarioVersion version = version(scenario, 1);
        Instant queued = Instant.parse("2026-10-17T12:00:00Z");
        StoredRobotExecution execution = repository.createExecution(UUID.randomUUID(), version.id(), PROJECT, ENVIRONMENT,
                UUID.randomUUID(), queued);

        assertThatThrownBy(() -> repository.transitionExecution(PROJECT, execution.id(), RobotExecutionStatus.PASSED,
                null, queued.plusSeconds(2), 0, null)).isInstanceOf(IllegalArgumentException.class);
        StoredRobotExecution running = repository.transitionExecution(PROJECT, execution.id(), RobotExecutionStatus.RUNNING,
                queued.plusSeconds(1), null, null, null);
        StoredRobotExecution passed = repository.transitionExecution(PROJECT, execution.id(), RobotExecutionStatus.PASSED,
                null, queued.plusSeconds(2), 0, null);
        assertThat(repository.transitionExecution(PROJECT, execution.id(), RobotExecutionStatus.PASSED,
                null, null, null, null)).isEqualTo(passed);
        assertThatThrownBy(() -> repository.transitionExecution(PROJECT, execution.id(), RobotExecutionStatus.FAILED,
                null, queued.plusSeconds(3), 1, "late callback"))
                .isInstanceOf(InvalidRobotExecutionTransitionException.class);

        StoredRobotExecutionReport report = repository.createReport(UUID.randomUUID(), execution.id(),
                RobotExecutionReportType.OUTPUT_XML, "executions/" + execution.id() + "/output.xml", HASH, 42L);
        assertThat(repository.listReports(execution.id())).containsExactly(report);
        assertThat(repository.listExecutions(PROJECT, scenario.id())).extracting(StoredRobotExecution::id)
                .contains(execution.id());
        assertThat(running.status()).isEqualTo(RobotExecutionStatus.RUNNING);
    }

    @Test
    void acceptsTerminalFailureDirectlyFromQueuedWhenRunnerFinishedBeforeFirstPoll() {
        StoredRobotScenario scenario = scenario("Queued terminal result");
        StoredRobotScenarioVersion version = version(scenario, 1);
        Instant queued = Instant.parse("2026-10-17T12:00:00Z");
        StoredRobotExecution execution = repository.createExecution(UUID.randomUUID(), version.id(), PROJECT, ENVIRONMENT,
                UUID.randomUUID(), queued);

        StoredRobotExecution failed = repository.transitionExecution(PROJECT, execution.id(), RobotExecutionStatus.FAILED,
                queued.plusSeconds(1), queued.plusSeconds(2), 1, "expected assertion failure");

        assertThat(failed.status()).isEqualTo(RobotExecutionStatus.FAILED);
        assertThat(failed.exitCode()).isEqualTo(1);
        assertThat(failed.startedAt()).isEqualTo(queued.plusSeconds(1));
        assertThat(failed.finishedAt()).isEqualTo(queued.plusSeconds(2));
    }

    @Test
    void persistsUnknownForStartingQueuedAndRunningWithoutInventingStartTime() {
        StoredRobotScenario scenario = scenario("Ambiguous Runner start");
        StoredRobotScenarioVersion version = version(scenario, 1);
        Instant queued = Instant.parse("2026-10-17T12:00:00Z");
        Instant ambiguousAt = queued.plusSeconds(5);

        StoredRobotExecution starting = repository.claimExecution(UUID.randomUUID(), version.id(), PROJECT,
                ENVIRONMENT, "starting-" + UUID.randomUUID(), queued);
        StoredRobotExecution unknownStarting = repository.markUnknownWithRunnerExecution(PROJECT, starting.id(),
                starting.id(), "ambiguous", ambiguousAt).orElseThrow();
        assertThat(unknownStarting.status()).isEqualTo(RobotExecutionStatus.UNKNOWN);
        assertThat(unknownStarting.startedAt()).isNull();
        assertThat(unknownStarting.finishedAt()).isEqualTo(ambiguousAt);
        assertThat(repository.findExecution(PROJECT, starting.id())).contains(unknownStarting);

        StoredRobotExecution claimedQueued = repository.claimExecution(UUID.randomUUID(), version.id(), PROJECT,
                ENVIRONMENT, "queued-" + UUID.randomUUID(), queued.plusSeconds(10));
        StoredRobotExecution queuedExecution = repository.bindRunnerExecution(PROJECT, claimedQueued.id(),
                claimedQueued.id()).orElseThrow();
        StoredRobotExecution unknownQueued = repository.markUnknownWithRunnerExecution(PROJECT, queuedExecution.id(),
                queuedExecution.id(), "ambiguous", queued.plusSeconds(15)).orElseThrow();
        assertThat(unknownQueued.status()).isEqualTo(RobotExecutionStatus.UNKNOWN);
        assertThat(unknownQueued.startedAt()).isNull();

        StoredRobotExecution claimedRunning = repository.claimExecution(UUID.randomUUID(), version.id(), PROJECT,
                ENVIRONMENT, "running-" + UUID.randomUUID(), queued.plusSeconds(20));
        repository.bindRunnerExecution(PROJECT, claimedRunning.id(), claimedRunning.id()).orElseThrow();
        StoredRobotExecution running = repository.transitionExecution(PROJECT, claimedRunning.id(),
                RobotExecutionStatus.RUNNING, queued.plusSeconds(21), null, null, null);
        StoredRobotExecution unknownRunning = repository.markUnknownWithRunnerExecution(PROJECT, running.id(),
                running.id(), "ambiguous", queued.plusSeconds(25)).orElseThrow();
        assertThat(unknownRunning.status()).isEqualTo(RobotExecutionStatus.UNKNOWN);
        assertThat(unknownRunning.startedAt()).isEqualTo(queued.plusSeconds(21));
        assertThat(unknownRunning.finishedAt()).isEqualTo(queued.plusSeconds(25));
    }

    @Test
    void rejectsUnknownWithFinishBeforeQueueOrBeforeKnownStart() {
        StoredRobotScenario scenario = scenario("Invalid UNKNOWN timestamps");
        StoredRobotScenarioVersion version = version(scenario, 1);
        Instant queued = Instant.parse("2026-10-17T12:00:00Z");
        StoredRobotExecution starting = repository.claimExecution(UUID.randomUUID(), version.id(), PROJECT,
                ENVIRONMENT, "bad-queued-" + UUID.randomUUID(), queued);

        assertThatThrownBy(() -> repository.markUnknownWithRunnerExecution(PROJECT, starting.id(), starting.id(),
                "ambiguous", queued.minusSeconds(1))).isInstanceOf(DataIntegrityViolationException.class);

        StoredRobotExecution runningClaim = repository.claimExecution(UUID.randomUUID(), version.id(), PROJECT,
                ENVIRONMENT, "bad-started-" + UUID.randomUUID(), queued.plusSeconds(10));
        repository.bindRunnerExecution(PROJECT, runningClaim.id(), runningClaim.id()).orElseThrow();
        repository.transitionExecution(PROJECT, runningClaim.id(), RobotExecutionStatus.RUNNING,
                queued.plusSeconds(11), null, null, null);
        assertThatThrownBy(() -> repository.markUnknownWithRunnerExecution(PROJECT, runningClaim.id(),
                runningClaim.id(), "ambiguous", queued.plusSeconds(10)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void rejectsDuplicateRunnerExecutionIdForIdempotentCallbackCorrelation() {
        StoredRobotScenario scenario = scenario("Idempotence Runner");
        StoredRobotScenarioVersion version = version(scenario, 1);
        UUID runnerExecution = UUID.randomUUID();
        repository.createExecution(UUID.randomUUID(), version.id(), PROJECT, ENVIRONMENT, runnerExecution,
                Instant.parse("2026-10-17T12:00:00Z"));
        assertThatThrownBy(() -> repository.createExecution(UUID.randomUUID(), version.id(), PROJECT, ENVIRONMENT,
                runnerExecution, Instant.parse("2026-10-17T12:01:00Z")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void reportPathAndReportTypeAreConstrainedAndTransactionRollsBack() {
        StoredRobotScenario scenario = scenario("Rapports");
        StoredRobotExecution execution = repository.createExecution(UUID.randomUUID(), version(scenario, 1).id(), PROJECT,
                ENVIRONMENT, UUID.randomUUID(), Instant.parse("2026-10-17T12:00:00Z"));
        assertThatThrownBy(() -> repository.createReport(UUID.randomUUID(), execution.id(), RobotExecutionReportType.LOG_HTML,
                "../log.html", HASH, 1)).isInstanceOf(DataIntegrityViolationException.class);

        UUID reportOne = UUID.randomUUID();
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            repository.createReport(reportOne, execution.id(), RobotExecutionReportType.REPORT_HTML,
                    "reports/one.html", HASH, 1);
            repository.createReport(UUID.randomUUID(), execution.id(), RobotExecutionReportType.REPORT_HTML,
                    "reports/two.html", "b".repeat(64), 2);
        })).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(repository.listReports(execution.id())).isEmpty();
    }

    @Test
    void acceptsSafeReportReferencesUpTo512CharactersAndRejectsUnsafeValues() {
        StoredRobotScenario scenario = scenario("Rapport V7");
        StoredRobotExecution execution = repository.createExecution(UUID.randomUUID(), version(scenario, 1).id(), PROJECT,
                ENVIRONMENT, UUID.randomUUID(), Instant.parse("2026-10-17T12:00:00Z"));
        String maxLengthPath = "r" + "a".repeat(511);

        repository.createReport(UUID.randomUUID(), execution.id(), RobotExecutionReportType.REPORT_HTML,
                maxLengthPath, HASH, 1L);
        repository.createReport(UUID.randomUUID(), execution.id(), RobotExecutionReportType.LOG_HTML,
                "executions/log.html", HASH, 2L);
        repository.createReport(UUID.randomUUID(), execution.id(), RobotExecutionReportType.OUTPUT_XML,
                "executions/output.xml", HASH, 3L);

        assertThat(repository.listReports(execution.id())).extracting(StoredRobotExecutionReport::reportType)
                .containsExactlyInAnyOrder(RobotExecutionReportType.REPORT_HTML, RobotExecutionReportType.LOG_HTML,
                        RobotExecutionReportType.OUTPUT_XML);
        assertThatThrownBy(() -> repository.createReport(UUID.randomUUID(), execution.id(), RobotExecutionReportType.SCREENSHOT,
                "/absolute/report.html", HASH, 1L)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> repository.createReport(UUID.randomUUID(), execution.id(), RobotExecutionReportType.SCREENSHOT,
                "../report.html", HASH, 1L)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> repository.createReport(UUID.randomUUID(), execution.id(), RobotExecutionReportType.SCREENSHOT,
                "reports\\report.html", HASH, 1L)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> repository.createReport(UUID.randomUUID(), execution.id(), RobotExecutionReportType.SCREENSHOT,
                "reports/report?.html", HASH, 1L)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> repository.createReport(UUID.randomUUID(), execution.id(), RobotExecutionReportType.SCREENSHOT,
                "r" + "a".repeat(512), HASH, 1L)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> repository.createReport(UUID.randomUUID(), execution.id(), RobotExecutionReportType.SCREENSHOT,
                "reports/sha.html", "A".repeat(64), 1L)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void pagesHistoryWithIdenticalCountFiltersAndDoesNotLeakOtherProjectTotals() {
        StoredRobotScenario scenario = scenario("Historique paginé");
        StoredRobotScenarioVersion v1 = version(scenario, 1);
        StoredRobotScenarioVersion v2 = version(scenario, 2);
        Instant first = Instant.parse("2026-10-18T10:00:00Z");
        repository.createExecution(UUID.randomUUID(), v1.id(), PROJECT, ENVIRONMENT, UUID.randomUUID(), first);
        repository.createExecution(UUID.randomUUID(), v2.id(), PROJECT, ENVIRONMENT, UUID.randomUUID(), first.plusSeconds(1));

        // Each optional predicate is also exercised independently.  This catches a
        // parameter-position mismatch between the COUNT query and the page query.
        assertThat(repository.countExecutionHistory(PROJECT, scenario.id(), null, null, null, null, null)).isEqualTo(2);
        assertThat(repository.countExecutionHistory(PROJECT, scenario.id(), null, null, null, first, null)).isEqualTo(2);
        assertThat(repository.countExecutionHistory(PROJECT, scenario.id(), null, null, null, null, first)).isEqualTo(1);
        assertThat(repository.countExecutionHistory(PROJECT, scenario.id(), v1.id(), null, null, null, null)).isEqualTo(1);
        assertThat(repository.countExecutionHistory(PROJECT, scenario.id(), null, ENVIRONMENT, null, null, null)).isEqualTo(2);
        assertThat(repository.countExecutionHistory(PROJECT, scenario.id(), null, null, RobotExecutionStatus.QUEUED, null, null)).isEqualTo(2);
        assertThat(repository.listExecutionHistory(PROJECT, scenario.id(), null, null, null, null, null,
                "queuedAt", false, 1, 0)).extracting(StoredRobotExecution::scenarioVersionId).containsExactly(v2.id());
        assertThat(repository.countExecutionHistory(PROJECT, scenario.id(), v1.id(), ENVIRONMENT, RobotExecutionStatus.QUEUED,
                first, first)).isEqualTo(1);
        assertThat(repository.listExecutionHistory(PROJECT, scenario.id(), v1.id(), ENVIRONMENT, RobotExecutionStatus.QUEUED,
                first, first, "queuedAt", true, 25, 0)).extracting(StoredRobotExecution::scenarioVersionId).containsExactly(v1.id());
        assertThat(repository.countExecutionHistory(UUID.randomUUID(), scenario.id(), null, null, null, null, null)).isZero();
    }

    @Test
    void keepsReplayOriginInSameProjectAndRejectsSelfReference() {
        StoredRobotScenario scenario = scenario("Replay origin");
        StoredRobotScenarioVersion version = version(scenario, 1);
        StoredRobotExecution origin = repository.createExecution(UUID.randomUUID(), version.id(), PROJECT, ENVIRONMENT,
                UUID.randomUUID(), Instant.parse("2026-10-18T10:00:00Z"));
        StoredRobotExecution replay = repository.claimReplayExecution(UUID.randomUUID(), version.id(), PROJECT, ENVIRONMENT,
                origin.id(), "replay-" + UUID.randomUUID(), Instant.parse("2026-10-18T10:01:00Z"));

        assertThat(replay.replayedFromExecutionId()).isEqualTo(origin.id());
        assertThatThrownBy(() -> jdbc.update("""
                UPDATE edupilot_test.test_robot_execution
                   SET replayed_from_execution_id = id WHERE id = ?
                """, replay.id())).isInstanceOf(DataIntegrityViolationException.class);
    }

    private StoredRobotScenario scenario(String name) {
        return repository.createScenario(UUID.randomUUID(), PROJECT, name, null);
    }

    private StoredRobotScenarioVersion version(StoredRobotScenario scenario, int number) {
        return repository.createVersion(UUID.randomUUID(), scenario.id(), PROJECT, number,
                "Verifier la page " + number, "{\"name\":\"scenario-" + number + "\",\"steps\":[]}",
                "*** Test Cases ***\nScenario " + number + "\n    No Operation\n", HASH,
                3L);
    }
}
