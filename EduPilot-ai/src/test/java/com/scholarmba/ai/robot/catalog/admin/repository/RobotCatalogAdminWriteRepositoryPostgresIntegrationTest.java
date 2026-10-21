package com.scholarmba.ai.robot.catalog.admin.repository;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Uses an isolated Testcontainers database and never connects to Docker Compose PostgreSQL. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RobotCatalogAdminWriteRepositoryPostgresIntegrationTest {
    private static final UUID EDUPILOT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID COMMON = UUID.fromString("00000000-0000-0000-0000-000000002001");
    private static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("edupilot_content_change_test")
            .withUsername("content_change_test")
            .withPassword("content_change_test");

    private JdbcTemplate jdbc;
    private RobotCatalogAdminWriteRepository repository;

    @BeforeAll
    void migrateIsolatedDatabase() {
        DataSource source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .createSchemas(true).locations("classpath:db/test-platform").load().migrate();
        jdbc = new JdbcTemplate(source);
        repository = new RobotCatalogAdminWriteRepository(jdbc);
    }

    @Test
    void findsOtherActiveCatalogsUsingTheSameResource() {
        insertOtherActiveProject();

        List<UUID> affected = repository.lockOtherActiveProjectsUsingResource(EDUPILOT, COMMON);

        assertThat(affected).containsExactly(OTHER);
    }

    @Test
    void clearsOnlyThePhysicalProofColumnsOnTheSharedResource() {
        jdbc.update("UPDATE edupilot_test.robot_resource SET sha256 = ?, physical_verified_at = CURRENT_TIMESTAMP WHERE id = ?",
                "a".repeat(64), COMMON);

        assertThat(repository.clearPhysicalProof(COMMON)).isTrue();
        assertThat(jdbc.queryForObject("SELECT sha256 IS NULL AND physical_verified_at IS NULL "
                + "FROM edupilot_test.robot_resource WHERE id = ?", Boolean.class, COMMON)).isTrue();
        assertThat(jdbc.queryForObject("SELECT catalog_configured FROM edupilot_test.test_project_robot_profile "
                + "WHERE project_id = ?", Boolean.class, EDUPILOT)).isTrue();
    }

    private void insertOtherActiveProject() {
        jdbc.update("""
                INSERT INTO edupilot_test.test_project
                    (id, technical_key, name, application_type, active, robot_configured, configuration_version)
                VALUES (?, 'other-project', 'Other project', 'WEB', TRUE, TRUE, 3)
                ON CONFLICT (id) DO NOTHING
                """, OTHER);
        jdbc.update("""
                INSERT INTO edupilot_test.test_project_robot_resource (project_id, resource_id, import_order, active)
                VALUES (?, ?, 0, TRUE) ON CONFLICT (project_id, resource_id) DO UPDATE SET active = TRUE
                """, OTHER, COMMON);
        jdbc.update("""
                INSERT INTO edupilot_test.test_project_robot_profile
                    (project_id, catalog_version, catalog_configured, resources_configured,
                     validated_configuration_version, validated_at, activated_at)
                VALUES (?, '1.0', TRUE, TRUE, 3, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                ON CONFLICT (project_id) DO UPDATE SET catalog_configured = TRUE, resources_configured = TRUE,
                    validated_configuration_version = 3, validated_at = CURRENT_TIMESTAMP, activated_at = CURRENT_TIMESTAMP
                """, OTHER);
    }
}
