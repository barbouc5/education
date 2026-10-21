package com.scholarmba.ai.robot.catalog.admin.repository;

import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public class RobotResourceRegistryRepository {
    private final JdbcTemplate jdbcTemplate;

    public RobotResourceRegistryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<AdminRobotResource> findAllForProject(UUID projectId) {
        return jdbcTemplate.query("""
                SELECT r.id, r.technical_key, r.display_name, r.relative_path, r.sha256, r.physical_verified_at,
                       r.active AS registry_active, prr.project_id IS NOT NULL AS associated,
                       prr.active AS association_active, prr.import_order
                  FROM edupilot_test.robot_resource r
                  LEFT JOIN edupilot_test.test_project_robot_resource prr
                    ON prr.resource_id = r.id AND prr.project_id = ?
                 ORDER BY r.technical_key, r.id
                """, (rs, row) -> new AdminRobotResource(
                rs.getObject("id", UUID.class), rs.getString("technical_key"),
                rs.getString("display_name"), rs.getString("relative_path"), rs.getString("sha256"),
                rs.getTimestamp("physical_verified_at") == null ? null : rs.getTimestamp("physical_verified_at").toInstant(),
                rs.getBoolean("registry_active"), rs.getBoolean("associated"),
                rs.getObject("association_active", Boolean.class), rs.getObject("import_order", Integer.class)
        ), projectId);
    }
}
