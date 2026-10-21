package com.scholarmba.ai.project.repository;

import com.scholarmba.ai.project.model.TestEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class TestEnvironmentRepository {
    private static final String COLUMNS = """
            id, project_id, code, name, browser_base_url, runner_base_url,
            active, created_at, updated_at
            """;

    private final JdbcTemplate jdbcTemplate;

    public TestEnvironmentRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<TestEnvironment> findByProjectId(UUID projectId) {
        return jdbcTemplate.query("SELECT " + COLUMNS + " FROM edupilot_test.test_environment "
                        + "WHERE project_id = ? ORDER BY code", this::map, projectId);
    }

    public Optional<TestEnvironment> findById(UUID id) {
        return jdbcTemplate.query("SELECT " + COLUMNS + " FROM edupilot_test.test_environment WHERE id = ?",
                this::map, id).stream().findFirst();
    }

    public Optional<TestEnvironment> findByProjectAndCode(UUID projectId, String code) {
        return jdbcTemplate.query("SELECT " + COLUMNS + " FROM edupilot_test.test_environment "
                        + "WHERE project_id = ? AND code = ?", this::map, projectId, code)
                .stream().findFirst();
    }

    public TestEnvironment insert(TestEnvironment environment) {
        jdbcTemplate.update("""
                INSERT INTO edupilot_test.test_environment
                (id, project_id, code, name, browser_base_url, runner_base_url, active)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, environment.id(), environment.projectId(), environment.code(), environment.name(),
                environment.browserBaseUrl(), environment.runnerBaseUrl(), environment.active());
        return findById(environment.id()).orElseThrow();
    }

    public Optional<TestEnvironment> update(UUID id, UUID projectId, String name, String browserBaseUrl,
                                             String runnerBaseUrl, boolean active) {
        int changed = jdbcTemplate.update("""
                UPDATE edupilot_test.test_environment
                   SET name = ?, browser_base_url = ?, runner_base_url = ?, active = ?, updated_at = CURRENT_TIMESTAMP
                 WHERE id = ? AND project_id = ?
                """, name, browserBaseUrl, runnerBaseUrl, active, id, projectId);
        return changed == 1 ? findById(id) : Optional.empty();
    }

    private TestEnvironment map(ResultSet rs, int row) throws SQLException {
        return new TestEnvironment(
                rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getString("code"),
                rs.getString("name"), rs.getString("browser_base_url"), rs.getString("runner_base_url"),
                rs.getBoolean("active"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }
}
