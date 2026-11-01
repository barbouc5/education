package com.scholarmba.ai.robot.preview;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Append-only ancestry, separate from the authenticated preview and immutable published versions. */
@Repository
public class DeterministicVersionLineageRepository {
    private final JdbcTemplate jdbc;

    public DeterministicVersionLineageRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void insert(UUID project, UUID scenario, UUID version, UUID baseVersion, String requestHash) {
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_scenario_version_lineage
                (version_id, project_id, scenario_id, base_version_id, request_hash)
                VALUES (?, ?, ?, ?, ?)
                """, version, project, scenario, baseVersion, requestHash);
    }

    public Optional<Lineage> find(UUID project, UUID scenario, UUID version) {
        return jdbc.query("""
                SELECT * FROM edupilot_test.test_robot_scenario_version_lineage
                WHERE project_id = ? AND scenario_id = ? AND version_id = ?
                """, (rs, row) -> new Lineage(rs.getObject("version_id", UUID.class),
                rs.getObject("base_version_id", UUID.class), rs.getString("request_hash"),
                rs.getTimestamp("created_at").toInstant()), project, scenario, version).stream().findFirst();
    }

    public record Lineage(UUID versionId, UUID baseVersionId, String requestHash, Instant createdAt) { }
}
