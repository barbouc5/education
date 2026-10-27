package com.scholarmba.ai.robot.scenario.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Runs only when an explicitly supplied, disposable JDBC URL is present. */
@EnabledIfSystemProperty(named = "edupilot.v7.jdbc-url", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FlywayV7PostgresIntegrationTest {
    private static final UUID PROJECT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID ENVIRONMENT = UUID.fromString("00000000-0000-0000-0000-000000000101");
    private static final String HASH = "a".repeat(64);
    private RobotScenarioPersistenceRepository repository;

    @BeforeAll
    void migrateV1ThroughV8OnExplicitIsolatedDatabase() {
        String url = System.getProperty("edupilot.v7.jdbc-url");
        String user = System.getProperty("edupilot.v7.jdbc-user");
        String password = System.getProperty("edupilot.v7.jdbc-password");
        DataSource source = new DriverManagerDataSource(url, user, password);
        Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .createSchemas(true).locations("classpath:db/test-platform").target("8").load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(source);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.flyway_schema_history WHERE success AND version IS NOT NULL", Integer.class))
                .isEqualTo(8);
        repository = new RobotScenarioPersistenceRepository(jdbc);
    }

    @Test
    void v7AcceptsSafePathsAndRejectsUnsafeReferencesAndHashes() {
        StoredRobotScenario scenario = repository.createScenario(UUID.randomUUID(), PROJECT, "V7 paths", null);
        StoredRobotScenarioVersion version = repository.createVersion(UUID.randomUUID(), scenario.id(), PROJECT, 1,
                "V7", "{\"steps\":[]}", "*** Test Cases ***\nV7\n    No Operation\n", HASH, 3L);
        StoredRobotExecution execution = repository.createExecution(UUID.randomUUID(), version.id(), PROJECT, ENVIRONMENT,
                UUID.randomUUID(), Instant.parse("2026-10-17T12:00:00Z"));

        repository.createReport(UUID.randomUUID(), execution.id(), RobotExecutionReportType.REPORT_HTML,
                "r" + "a".repeat(511), HASH, 1L);
        repository.createReport(UUID.randomUUID(), execution.id(), RobotExecutionReportType.LOG_HTML,
                "executions/log.html", HASH, 1L);
        repository.createReport(UUID.randomUUID(), execution.id(), RobotExecutionReportType.OUTPUT_XML,
                "executions/output.xml", HASH, 1L);
        assertThat(repository.listReports(execution.id())).hasSize(3);

        assertRejected(execution.id(), "/absolute/report.html", HASH);
        assertRejected(execution.id(), "../report.html", HASH);
        assertRejected(execution.id(), "reports\\report.html", HASH);
        assertRejected(execution.id(), "reports/report?.html", HASH);
        assertRejected(execution.id(), "r" + "a".repeat(512), HASH);
        assertRejected(execution.id(), "reports/hash.html", "A".repeat(64));
    }

    private void assertRejected(UUID executionId, String path, String hash) {
        assertThatThrownBy(() -> repository.createReport(UUID.randomUUID(), executionId,
                RobotExecutionReportType.SCREENSHOT, path, hash, 1L)).isInstanceOf(DataIntegrityViolationException.class);
    }
}
