package com.scholarmba.ai.operations;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Fresh disposable database only; no Compose configuration or existing data access. */
@Testcontainers(disabledWithoutDocker = true)
class MigrationCommandPostgresIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:15-alpine")
            .withDatabaseName("migration_fixture").withUsername("fixture").withPassword("synthetic-fixture-only")
            .withTmpFs(java.util.Map.of("/var/lib/postgresql/data", "rw"));

    @Test void freshInstallationAndUpdatePreserveDataAndRejectChangedHistory() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var jdbc = new JdbcTemplate(source);
        var flyway = Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .locations("classpath:db/test-platform").ignoreMigrationPatterns("*:pending").cleanDisabled(true).load();
        MigrationCommand.execute(flyway, "validate");
        assertThat(jdbc.queryForObject("SELECT to_regclass('edupilot_test.flyway_schema_history')", String.class)).isNull();
        MigrationCommand.execute(flyway, "migrate");
        var projects = jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_project", Integer.class);
        var history = jdbc.queryForObject("SELECT count(*) FROM edupilot_test.flyway_schema_history", Integer.class);
        assertThat(projects).isPositive(); assertThat(history).isPositive();
        MigrationCommand.execute(flyway, "validate");
        MigrationCommand.execute(flyway, "migrate");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_project", Integer.class)).isEqualTo(projects);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.flyway_schema_history", Integer.class)).isEqualTo(history);
        jdbc.update("UPDATE edupilot_test.flyway_schema_history SET checksum = 42 WHERE version = '1'");
        assertThatThrownBy(() -> MigrationCommand.execute(flyway, "validate")).isInstanceOf(org.flywaydb.core.api.FlywayException.class);
    }

    @Test void concurrentMaintenanceKeepsOnePhysicalOperationUnderAPostgresSessionLock() throws Exception {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var catalog = mock(com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService.class);
        var preparation = mock(com.scholarmba.ai.robot.catalog.admin.service.LocalDemoCatalogPreparationService.class);
        var certifications = mock(com.scholarmba.ai.robot.catalog.certification.CertificationRepository.class);
        var project = java.util.UUID.fromString("00000000-0000-0000-0000-000000000001");
        var env = new org.springframework.mock.env.MockEnvironment(); env.setActiveProfiles("local");
        var maintenance = new com.scholarmba.ai.robot.catalog.admin.service.LocalCatalogMaintenance(
                catalog, preparation, new JdbcTemplate(source), certifications, env);
        when(catalog.loadRequiredForGeneration(project)).thenThrow(new com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException(
                "expired", "CATALOG_CERTIFICATION_EXPIRED", 1L)).thenReturn(null);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        when(preparation.prepare(project)).thenAnswer(call -> {
            entered.countDown();
            if (!release.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("fixture timed out");
            return new com.scholarmba.ai.robot.catalog.admin.dto.LocalCatalogPreparationResponse(project, 1, "READY", false,
                    java.util.List.of(), null, null, null, null);
        });
        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var first = pool.submit(maintenance::scheduledCheck);
            assertThat(entered.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            maintenance.scheduledCheck(); // A second connection must not enter physical preparation.
            // prepare() is synchronized. Verifying it while its Answer holds the monitor
            // would block the test itself until the fixture times out.
            verify(catalog, times(1)).loadRequiredForGeneration(project);
            release.countDown(); first.get(10, java.util.concurrent.TimeUnit.SECONDS);
            verify(preparation, times(1)).prepare(project);
            maintenance.scheduledCheck(); // Lock released; ordinary admission is checked again.
            verify(catalog, times(3)).loadRequiredForGeneration(project);
        } finally { release.countDown(); pool.shutdownNow(); }
    }
}
