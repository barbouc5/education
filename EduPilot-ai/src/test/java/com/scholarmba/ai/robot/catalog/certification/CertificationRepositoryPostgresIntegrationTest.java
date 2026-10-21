package com.scholarmba.ai.robot.catalog.certification;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Runs only against a Testcontainers database; it never reads Docker Compose configuration. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CertificationRepositoryPostgresIntegrationTest {
    private static final UUID PROJECT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("edupilot_certification_test").withUsername("certification_test").withPassword("certification_test");
    private JdbcTemplate jdbc;
    private CertificationRepository repository;
    private TransactionTemplate transaction;

    @BeforeAll void migrateIsolatedDatabase() {
        DataSource source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .createSchemas(true).locations("classpath:db/test-platform").load().migrate();
        jdbc = new JdbcTemplate(source);
        repository = new CertificationRepository(jdbc);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
    }

    @Test void persistsV4CertificationWithJsonbWithoutChangingCatalogLifecycle() {
        insert("nonce-one", "a".repeat(64));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_project_robot_resource_certification WHERE nonce = 'nonce-one'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT report->>'runnerId' FROM edupilot_test.test_project_robot_resource_certification WHERE nonce = 'nonce-one'", String.class)).isEqualTo("runner-test");
        assertThat(jdbc.queryForObject("SELECT catalog_configured FROM edupilot_test.test_project_robot_profile WHERE project_id = ?", Boolean.class, PROJECT)).isTrue();
        assertThat(jdbc.queryForObject("SELECT activated_at IS NOT NULL FROM edupilot_test.test_project_robot_profile WHERE project_id = ?", Boolean.class, PROJECT)).isTrue();
    }

    @Test void enforcesNonceAndAttestationHashUniqueness() {
        insert("nonce-two", "b".repeat(64));
        assertThatThrownBy(() -> insert("nonce-two", "c".repeat(64))).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert("nonce-three", "b".repeat(64))).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test void rollsBackEntireTransactionOnInsertionFailure() {
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            insert("nonce-four", "d".repeat(64));
            insert("nonce-four", "e".repeat(64));
        })).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_project_robot_resource_certification WHERE nonce = 'nonce-four'", Integer.class)).isZero();
    }

    @Test void certificationRowsRemainBoundToSeedProjectAndConfigurationVersion() {
        insert("nonce-five", "f".repeat(64));
        assertThat(jdbc.queryForObject("SELECT configuration_version FROM edupilot_test.test_project_robot_resource_certification WHERE nonce = 'nonce-five'", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT project_id FROM edupilot_test.test_project_robot_resource_certification WHERE nonce = 'nonce-five'", UUID.class)).isEqualTo(PROJECT);
    }

    private void insert(String nonce, String attestationHash) {
        repository.insert(UUID.randomUUID(), PROJECT, 1L, "1".repeat(64), "runner-test", "1",
                "sha256:" + "a".repeat(64), "test-key", Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-01-01T00:15:00Z"), nonce, attestationHash, "signature",
                "{\"runnerId\":\"runner-test\",\"resources\":[{\"relativePath\":\"common.robot\"}]}");
    }
}
