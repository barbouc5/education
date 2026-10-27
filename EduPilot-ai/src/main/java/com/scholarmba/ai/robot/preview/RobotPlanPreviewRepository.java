package com.scholarmba.ai.robot.preview;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

@Repository
public class RobotPlanPreviewRepository {
    private final JdbcTemplate jdbc;
    public RobotPlanPreviewRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void insert(PreviewEvidence evidence, String payload, String hash) {
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_plan_preview
                (id, project_id, actor_id, actor_origin, expires_at, evidence, integrity_hash)
                VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
                """, evidence.id(), evidence.projectId(), evidence.actor().id(), evidence.actor().origin().name(),
                evidence.expiresAt().atOffset(ZoneOffset.UTC), payload, hash);
    }

    public Optional<StoredPreview> lock(UUID projectId, UUID id) {
        return jdbc.query("""
                SELECT * FROM edupilot_test.test_robot_plan_preview WHERE project_id = ? AND id = ? FOR UPDATE
                """, (rs, row) -> new StoredPreview(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class),
                rs.getObject("actor_id", UUID.class), rs.getString("actor_origin"), rs.getTimestamp("expires_at").toInstant(),
                rs.getString("evidence"), rs.getString("integrity_hash"), rs.getString("request_hash"),
                rs.getObject("scenario_id", UUID.class), rs.getObject("version_id", UUID.class),
                rs.getTimestamp("consumed_at") == null ? null : rs.getTimestamp("consumed_at").toInstant()), projectId, id)
                .stream().findFirst();
    }

    public void consume(UUID projectId, UUID id, String requestHash, UUID scenarioId, UUID versionId) {
        if (jdbc.update("""
                UPDATE edupilot_test.test_robot_plan_preview
                SET request_hash = ?, scenario_id = ?, version_id = ?, consumed_at = clock_timestamp()
                WHERE project_id = ? AND id = ? AND consumed_at IS NULL
                """, requestHash, scenarioId, versionId, projectId, id) != 1)
            throw new PreviewException(409, "PREVIEW_ALREADY_CONSUMED");
    }

    public void provenance(UUID versionId, PreviewEvidence evidence, String payload, String hash) {
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_scenario_provenance
                (version_id, project_id, preview_id, actor_id, actor_origin, evidence, integrity_hash)
                VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
                """, versionId, evidence.projectId(), evidence.id(), evidence.actor().id(),
                evidence.actor().origin().name(), payload, hash);
    }

    /** Project lock is acquired first. Resource share locks protect global proof promotion across projects. */
    public void lockResources(UUID projectId) {
        jdbc.query("""
                SELECT r.id FROM edupilot_test.robot_resource r
                JOIN edupilot_test.test_project_robot_resource pr ON pr.resource_id = r.id
                WHERE pr.project_id = ? AND pr.active = TRUE AND r.active = TRUE
                ORDER BY r.id FOR SHARE OF r
                """, (rs, row) -> rs.getObject(1, UUID.class), projectId);
    }
}
