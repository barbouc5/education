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
            robot_configured, configuration_version, project_revision, created_at, updated_at, test_engine
            """;

    private final JdbcTemplate jdbcTemplate;

    public TestProjectRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<com.scholarmba.ai.project.dto.TestEngineResponse> findAvailableTestEngines() {
        return jdbcTemplate.query("SELECT code, label FROM edupilot_test.test_engine WHERE active ORDER BY label, code",
                (rs, row) -> new com.scholarmba.ai.project.dto.TestEngineResponse(rs.getString("code"), rs.getString("label")))
                .stream().filter(engine -> java.util.Arrays.stream(com.scholarmba.ai.project.model.TestEngine.values())
                        .anyMatch(supported -> supported.name().equals(engine.code()))).toList();
    }

    /** Lock the registry entry until project creation commits, preventing concurrent deactivation. */
    public boolean lockAvailableTestEngine(com.scholarmba.ai.project.model.TestEngine engine) {
        return !jdbcTemplate.query("SELECT code FROM edupilot_test.test_engine WHERE code = ? AND active FOR SHARE",
                (rs, row) -> rs.getString("code"), engine.name()).isEmpty();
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
                (id, technical_key, name, description, application_type, active, robot_configured, test_engine)
                VALUES (?, ?, ?, ?, ?, ?, FALSE, ?)
                """, project.id(), project.technicalKey(), project.name(), project.description(),
                project.applicationType(), project.active(), project.testEngine().name());
        return findById(project.id()).orElseThrow();
    }

    public Optional<TestProject> update(UUID id, String name, String description, String applicationType,
                                        boolean active, long expectedRevision) {
        int changed = jdbcTemplate.update("""
                UPDATE edupilot_test.test_project
                   SET name = ?, description = ?, application_type = ?, active = ?,
                       project_revision = project_revision + 1, updated_at = CURRENT_TIMESTAMP
                 WHERE id = ? AND project_revision = ?
                """, name, description, applicationType, active, id, expectedRevision);
        return changed == 1 ? findById(id) : Optional.empty();
    }

    private TestProject map(ResultSet rs, int row) throws SQLException {
        return new TestProject(
                rs.getObject("id", UUID.class), rs.getString("technical_key"), rs.getString("name"),
                rs.getString("description"), rs.getString("application_type"), rs.getBoolean("active"),
                rs.getBoolean("robot_configured"), rs.getLong("configuration_version"), rs.getLong("project_revision"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant(),
                com.scholarmba.ai.project.model.TestEngine.valueOf(rs.getString("test_engine"))
        );
    }
}
