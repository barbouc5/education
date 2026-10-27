package com.scholarmba.ai.robot.preview;

import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persists deterministic proof JSON in the versioned preview store introduced by V9. */
@Repository
public class DeterministicPreviewRepository {
    private final JdbcTemplate jdbc;

    public DeterministicPreviewRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(DeterministicPreviewEvidence evidence, String payload, String integrityMac) {
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_plan_preview
                (id, project_id, actor_id, actor_origin, expires_at, evidence, integrity_hash)
                VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
                """, evidence.id(), evidence.projectId(), evidence.actor().id(), evidence.actor().origin().name(),
                evidence.expiresAt().atOffset(ZoneOffset.UTC), payload, integrityMac);
    }

    public void provenance(java.util.UUID versionId, DeterministicPreviewEvidence evidence,
            String payload, String integrityMac) {
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_scenario_provenance
                (version_id, project_id, preview_id, actor_id, actor_origin, evidence, integrity_hash)
                VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
                """, versionId, evidence.projectId(), evidence.id(), evidence.actor().id(),
                evidence.actor().origin().name(), payload, integrityMac);
    }
}
