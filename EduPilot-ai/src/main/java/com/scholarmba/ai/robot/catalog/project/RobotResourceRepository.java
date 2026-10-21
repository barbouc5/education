package com.scholarmba.ai.robot.catalog.project;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public class RobotResourceRepository {
    private final JdbcTemplate jdbcTemplate;

    public RobotResourceRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<ProjectRobotResource> findActiveByProjectId(UUID projectId) {
        return jdbcTemplate.query("""
                SELECT r.id, r.technical_key, r.display_name, r.relative_path, r.sha256,
                       prr.import_order
                  FROM edupilot_test.test_project_robot_resource prr
                  JOIN edupilot_test.robot_resource r ON r.id = prr.resource_id
                 WHERE prr.project_id = ?
                   AND prr.active = TRUE
                   AND r.active = TRUE
                 ORDER BY prr.import_order, r.technical_key
                """, (rs, row) -> new ProjectRobotResource(
                rs.getObject("id", UUID.class),
                rs.getString("technical_key"),
                rs.getString("display_name"),
                rs.getString("relative_path"),
                rs.getString("sha256"),
                rs.getInt("import_order")
        ), projectId);
    }
}
