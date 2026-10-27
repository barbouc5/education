package com.scholarmba.ai.robot.catalog.project;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public class ProjectRobotProfileRepository {
    private final JdbcTemplate jdbcTemplate;

    public ProjectRobotProfileRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public boolean isDesignEnabled(UUID projectId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT design_enabled FROM edupilot_test.test_project_robot_profile WHERE project_id = ?", Boolean.class, projectId));
    }

    public Optional<ProjectRobotProfile> findByProjectId(UUID projectId) {
        return jdbcTemplate.query("""
                SELECT project_id, catalog_version, test_setup_keyword, test_teardown_keyword,
                       catalog_configured, resources_configured
                  FROM edupilot_test.test_project_robot_profile
                 WHERE project_id = ?
                """, (rs, row) -> new ProjectRobotProfile(
                rs.getObject("project_id", UUID.class),
                rs.getString("catalog_version"),
                rs.getString("test_setup_keyword"),
                rs.getString("test_teardown_keyword"),
                rs.getBoolean("catalog_configured"),
                rs.getBoolean("resources_configured")
        ), projectId).stream().findFirst();
    }
}
