package com.scholarmba.ai.robot.catalog.certification;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

@Repository
public class CertificationRepository {
    private final JdbcTemplate jdbc;

    public CertificationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID id, UUID project, long version, String manifest, String runner, String verifier,
                       String image, String key, Instant verified, Instant expires, String nonce, String hash,
                       String signature, String report) {
        jdbc.update("INSERT INTO edupilot_test.test_project_robot_resource_certification "
                        + "(id,project_id,configuration_version,manifest_hash,runner_id,verifier_version,image_digest,"
                        + "key_id,verified_at,expires_at,nonce,attestation_hash,signature,report) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,CAST(? AS jsonb))",
                id, project, version, manifest, runner, verifier, image, key,
                verified.atOffset(ZoneOffset.UTC), expires.atOffset(ZoneOffset.UTC),
                nonce, hash, signature, report);
    }

    public Optional<StoredCertification> findCurrent(UUID project, long version) {
        return jdbc.query("SELECT project_id, configuration_version, manifest_hash, nonce, report, verified_at, expires_at, attestation_hash "
                        + "FROM edupilot_test.test_project_robot_resource_certification "
                        + "WHERE project_id = ? AND configuration_version = ? AND expires_at > CURRENT_TIMESTAMP "
                        + "ORDER BY created_at DESC, verified_at DESC, id DESC LIMIT 1",
                (rs, row) -> stored(rs), project, version)
                .stream().findFirst();
    }

    /** Latest attestation for the requested version, including expired rows for precise diagnostics. */
    public Optional<StoredCertification> findLatest(UUID project, long version) {
        return jdbc.query("SELECT project_id, configuration_version, manifest_hash, nonce, report, verified_at, expires_at, attestation_hash "
                        + "FROM edupilot_test.test_project_robot_resource_certification "
                        + "WHERE project_id = ? AND configuration_version = ? "
                        + "ORDER BY created_at DESC, verified_at DESC, id DESC LIMIT 1",
                (rs, row) -> stored(rs), project, version).stream().findFirst();
    }

    /** Latest project attestation regardless of version, used only to distinguish missing from stale certification. */
    public Optional<StoredCertification> findLatest(UUID project) {
        return jdbc.query("SELECT project_id, configuration_version, manifest_hash, nonce, report, verified_at, expires_at, attestation_hash "
                        + "FROM edupilot_test.test_project_robot_resource_certification "
                        + "WHERE project_id = ? ORDER BY created_at DESC, verified_at DESC, id DESC LIMIT 1",
                (rs, row) -> stored(rs), project).stream().findFirst();
    }

    /** Historical preparation proofs may reference a valid attestation that was later renewed or expired. */
    public boolean containsAttestation(UUID project, long version, String attestationHash) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM edupilot_test.test_project_robot_resource_certification "
                        + "WHERE project_id = ? AND configuration_version = ? AND attestation_hash = ?)",
                Boolean.class, project, version, attestationHash));
    }

    private StoredCertification stored(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new StoredCertification(rs.getObject("project_id", UUID.class), rs.getLong("configuration_version"),
                rs.getString("manifest_hash"), rs.getString("nonce"), rs.getString("report"),
                rs.getTimestamp("verified_at").toInstant(), rs.getTimestamp("expires_at").toInstant(),
                rs.getString("attestation_hash"));
    }

    public record StoredCertification(UUID projectId, long configurationVersion, String manifestHash,
                                      String nonce, String report, Instant verifiedAt, Instant expiresAt,
                                      String attestationHash) {
        /** Source-compatible constructor retained for phase 6.2/V4 focused fixtures. */
        public StoredCertification(String manifestHash, String nonce, String report, Instant expiresAt) {
            this(null, 0, manifestHash, nonce, report, null, expiresAt, null);
        }
    }
}
