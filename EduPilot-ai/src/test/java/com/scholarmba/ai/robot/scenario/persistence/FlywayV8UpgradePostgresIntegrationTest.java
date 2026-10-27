package com.scholarmba.ai.robot.scenario.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** A genuine Flyway upgrade from V7 through the current schema, retaining historical V8 assertions. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FlywayV8UpgradePostgresIntegrationTest {
    private static final UUID PROJECT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID ENVIRONMENT = UUID.fromString("00000000-0000-0000-0000-000000000101");

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:15-alpine")
            .withDatabaseName("edupilot_v8_upgrade")
            .withUsername("v8_upgrade")
            .withPassword("v8_upgrade");

    private JdbcTemplate jdbc;
    private Flyway flyway;
    private UUID historicalExecutionId;

    @BeforeAll
    void restoreSchemaAtV7AndSeedHistoricalExecution() {
        DataSource source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        flyway = Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .createSchemas(true).locations("classpath:db/test-platform").target("7").load();
        flyway.migrate();
        jdbc = new JdbcTemplate(source);
        assertThat(historyCount()).isEqualTo(7);
        assertThat(columnExists("replayed_from_execution_id")).isFalse();

        UUID scenarioId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        historicalExecutionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_scenario (id, project_id, business_name, status)
                VALUES (?, ?, 'Historical replay upgrade', 'ACTIVE')
                """, scenarioId, PROJECT);
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_scenario_version
                    (id, scenario_id, project_id, version_number, business_description, robot_plan, robot_source,
                     robot_source_sha256, catalog_configuration_version)
                VALUES (?, ?, ?, 1, 'Historical V7 row', '{"steps":[]}'::jsonb, '*** Test Cases ***', ?, 1)
                """, versionId, scenarioId, PROJECT, "a".repeat(64));
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_execution
                    (id, scenario_version_id, project_id, environment_id, runner_execution_id, status, queued_at)
                VALUES (?, ?, ?, ?, ?, 'QUEUED', ?)
                """, historicalExecutionId, versionId, PROJECT, ENVIRONMENT, UUID.randomUUID(),
                Timestamp.from(java.time.Instant.parse("2026-10-18T12:00:00Z")));
    }

    @Test
    void migratesV7ThroughCurrentSchemaOnceAndPreservesHistoricalRows() {
        Flyway latest = Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("edupilot_test").defaultSchema("edupilot_test").createSchemas(true)
                .locations("classpath:db/test-platform").load();

        latest.migrate();

        assertThat(historyCount()).isEqualTo(12);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM edupilot_test.flyway_schema_history
                 WHERE success AND version = '8'
                """, Integer.class)).isEqualTo(1);
        assertThat(columnExists("replayed_from_execution_id")).isTrue();
        assertThat(jdbc.queryForObject("""
                SELECT replayed_from_execution_id IS NULL
                  FROM edupilot_test.test_robot_execution WHERE id = ?
                """, Boolean.class, historicalExecutionId)).isTrue();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM pg_constraint
                 WHERE conrelid = 'edupilot_test.test_robot_execution'::regclass
                   AND conname IN ('test_robot_execution_replayed_from_project_fk',
                                   'test_robot_execution_replayed_from_not_self')
                """, Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM pg_indexes
                 WHERE schemaname = 'edupilot_test' AND tablename = 'test_robot_execution'
                   AND indexname = 'test_robot_execution_replayed_from_idx'
                """, Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM edupilot_test.flyway_schema_history
                 WHERE success AND version = '12'
                """, Integer.class)).isEqualTo(1);

        latest.migrate();
        assertThat(historyCount()).isEqualTo(12);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM edupilot_test.flyway_schema_history
                 WHERE success AND version = '8'
                """, Integer.class)).isEqualTo(1);
    }

    private int historyCount() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM edupilot_test.flyway_schema_history
                 WHERE success AND version IS NOT NULL
                """, Integer.class);
    }

    private boolean columnExists(String column) {
        return jdbc.queryForObject("""
                SELECT exists (
                    SELECT 1 FROM information_schema.columns
                     WHERE table_schema = 'edupilot_test' AND table_name = 'test_robot_execution'
                       AND column_name = ?)
                """, Boolean.class, column);
    }
}
