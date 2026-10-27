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
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Runs only against a Testcontainers database; it never reads Docker Compose configuration. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CertificationRepositoryPostgresIntegrationTest {
    private static final UUID PROJECT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID PRECISION_PROJECT = UUID.fromString("00000000-0000-0000-0000-000000000099");
    private static final UUID ORDERING_PROJECT = UUID.fromString("00000000-0000-0000-0000-000000000098");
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

    @Test void readsLatestCertificationEvenWhenExpiredForPreciseEligibilityDiagnostics() {
        insert("nonce-six", "0".repeat(64));

        CertificationRepository.StoredCertification stored = repository.findLatest(PROJECT, 1L).orElseThrow();

        assertThat(stored.projectId()).isEqualTo(PROJECT);
        assertThat(stored.configurationVersion()).isEqualTo(1L);
        assertThat(stored.verifiedAt()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(stored.expiresAt()).isEqualTo(Instant.parse("2026-01-01T00:15:00Z"));
        assertThat(stored.attestationHash()).isEqualTo("0".repeat(64));
        assertThat(repository.findLatest(PROJECT)).contains(stored);
        assertThat(repository.findCurrent(PROJECT, 1L)).isEmpty();
        assertThat(repository.containsAttestation(PROJECT, 1L, "0".repeat(64))).isTrue();
        assertThat(repository.containsAttestation(PROJECT, 2L, "0".repeat(64))).isFalse();
        assertThat(repository.containsAttestation(PRECISION_PROJECT, 1L, "0".repeat(64))).isFalse();
    }

    @Test void timestamptzRoundsDuplicateAttestationDatesButJsonbRetainsSignedNanoseconds() throws Exception {
        jdbc.update("INSERT INTO edupilot_test.test_project (id, technical_key, name, application_type) VALUES (?, ?, ?, ?)",
                PRECISION_PROJECT, "cert-precision", "Certification precision fixture", "ANGULAR_SPRING");
        Instant verifiedAt = Instant.parse("2026-01-01T00:00:00.123456789Z");
        Instant expiresAt = Instant.parse("2026-01-01T00:15:00.987654321Z");
        RunnerCertification report = new RunnerCertification(PRECISION_PROJECT, 99, "1".repeat(64), "runner-test", "1",
                "sha256:" + "a".repeat(64), verifiedAt, expiresAt, "nonce-microsecond-regression",
                java.util.List.of(), java.util.List.of(), "test-key", "test-signature");
        String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(report);
        repository.insert(UUID.randomUUID(), PRECISION_PROJECT, 99L, "1".repeat(64), "runner-test", "1",
                "sha256:" + "a".repeat(64), "test-key", verifiedAt, expiresAt,
                report.nonce(), "9".repeat(64), report.signature(), json);

        CertificationRepository.StoredCertification stored = repository.findLatest(PRECISION_PROJECT, 99L).orElseThrow();
        RunnerCertification readReport = new ObjectMapper().findAndRegisterModules()
                .readValue(stored.report(), RunnerCertification.class);

        assertThat(stored.verifiedAt()).isEqualTo(postgresTimestamp(verifiedAt));
        assertThat(stored.expiresAt()).isEqualTo(postgresTimestamp(expiresAt));
        assertThat(readReport.verifiedAt()).isEqualTo(verifiedAt);
        assertThat(readReport.expiresAt()).isEqualTo(expiresAt);
        assertThat(stored.verifiedAt()).isNotEqualTo(readReport.verifiedAt());
    }

    @Test void latestCertificationUsesPersistedCreationOrderInsteadOfRunnerTimestamp() {
        jdbc.update("INSERT INTO edupilot_test.test_project (id, technical_key, name, application_type) VALUES (?, ?, ?, ?)",
                ORDERING_PROJECT, "cert-order", "Certification ordering fixture", "ANGULAR_SPRING");
        Instant base = Instant.now().truncatedTo(ChronoUnit.MICROS);
        UUID olderId = UUID.randomUUID();
        UUID newerId = UUID.randomUUID();
        repository.insert(olderId, ORDERING_PROJECT, 98L, "4".repeat(64), "runner-test", "1",
                "sha256:" + "a".repeat(64), "test-key", base.plusSeconds(10), base.plusSeconds(16 * 60),
                "ordering-older", "5".repeat(64), "signature", "{\"runnerId\":\"runner-test\"}");
        repository.insert(newerId, ORDERING_PROJECT, 98L, "4".repeat(64), "runner-test", "1",
                "sha256:" + "a".repeat(64), "test-key", base, base.plusSeconds(15 * 60),
                "ordering-newer", "6".repeat(64), "signature", "{\"runnerId\":\"runner-test\"}");
        jdbc.update("UPDATE edupilot_test.test_project_robot_resource_certification SET created_at = ? WHERE id = ?",
                base.minusSeconds(2).atOffset(ZoneOffset.UTC), olderId);
        jdbc.update("UPDATE edupilot_test.test_project_robot_resource_certification SET created_at = ? WHERE id = ?",
                base.minusSeconds(1).atOffset(ZoneOffset.UTC), newerId);

        assertThat(repository.findLatest(ORDERING_PROJECT, 98L).orElseThrow().nonce()).isEqualTo("ordering-newer");
        assertThat(repository.findCurrent(ORDERING_PROJECT, 98L).orElseThrow().nonce()).isEqualTo("ordering-newer");
    }

    private void insert(String nonce, String attestationHash) {
        repository.insert(UUID.randomUUID(), PROJECT, 1L, "1".repeat(64), "runner-test", "1",
                "sha256:" + "a".repeat(64), "test-key", Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-01-01T00:15:00Z"), nonce, attestationHash, "signature",
                "{\"runnerId\":\"runner-test\",\"resources\":[{\"relativePath\":\"common.robot\"}]}");
    }

    private Instant postgresTimestamp(Instant value) {
        return value.plusNanos(500).truncatedTo(ChronoUnit.MICROS);
    }
}
