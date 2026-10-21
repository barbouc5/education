package com.scholarmba.ai.project.repository;

import com.scholarmba.ai.project.model.TestProject;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class TestProjectRepository {
    private static final String COLUMNS = """
            id, technical_key, name, description, application_type, active,
            robot_configured, configuration_version, created_at, updated_at
            """;

    private final JdbcTemplate jdbcTemplate;

    public TestProjectRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<TestProject> findAll() {
        return jdbcTemplate.query(
                "SELECT " + COLUMNS + " FROM edupilot_test.test_project ORDER BY name, technical_key",
                this::map
        );
    }

    public Optional<TestProject> findById(UUID id) {
        return jdbcTemplate.query(
                "SELECT " + COLUMNS + " FROM edupilot_test.test_project WHERE id = ?",
                this::map,
                id
        ).stream().findFirst();
    }

    public Optional<TestProject> findByTechnicalKey(String key) {
        return jdbcTemplate.query(
                "SELECT " + COLUMNS + " FROM edupilot_test.test_project WHERE technical_key = ?",
                this::map,
                key
        ).stream().findFirst();
    }

    public TestProject insert(TestProject project) throws DuplicateKeyException {
        jdbcTemplate.update("""
                INSERT INTO edupilot_test.test_project
                (id, technical_key, name, description, application_type, active, robot_configured)
                VALUES (?, ?, ?, ?, ?, ?, FALSE)
                """, project.id(), project.technicalKey(), project.name(), project.description(),
                project.applicationType(), project.active());
        return findById(project.id()).orElseThrow();
    }

    public Optional<TestProject> update(UUID id, String name, String description, String applicationType,
                                        boolean active, long expectedVersion) {
        int changed = jdbcTemplate.update("""
                UPDATE edupilot_test.test_project
                   SET name = ?, description = ?, application_type = ?, active = ?,
                       configuration_version = configuration_version + 1, updated_at = CURRENT_TIMESTAMP
                 WHERE id = ? AND configuration_version = ?
                """, name, description, applicationType, active, id, expectedVersion);
        return changed == 1 ? findById(id) : Optional.empty();
    }

    private TestProject map(ResultSet rs, int row) throws SQLException {
        return new TestProject(
                rs.getObject("id", UUID.class), rs.getString("technical_key"), rs.getString("name"),
                rs.getString("description"), rs.getString("application_type"), rs.getBoolean("active"),
                rs.getBoolean("robot_configured"), rs.getLong("configuration_version"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant()
        );
    }
}
