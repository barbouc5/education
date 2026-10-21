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
        return jdbc.query("SELECT manifest_hash, nonce, report, expires_at "
                        + "FROM edupilot_test.test_project_robot_resource_certification "
                        + "WHERE project_id = ? AND configuration_version = ? AND expires_at > CURRENT_TIMESTAMP "
                        + "ORDER BY verified_at DESC, created_at DESC LIMIT 1",
                (rs, row) -> new StoredCertification(rs.getString("manifest_hash"), rs.getString("nonce"),
                        rs.getString("report"), rs.getTimestamp("expires_at").toInstant()), project, version)
                .stream().findFirst();
    }

    public record StoredCertification(String manifestHash, String nonce, String report, Instant expiresAt) { }
}
