package com.scholarmba.ai.robot.scenario.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.ArrayList;

/**
 * Persistence boundary for phase 5.  It is intentionally not wired into the existing
 * generation/execution endpoints yet: phase 5.3 will make those flows version-aware.
 */
@Repository
public class RobotScenarioPersistenceRepository {
    private final JdbcTemplate jdbc;

    public RobotScenarioPersistenceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public StoredRobotScenario createScenario(UUID id, UUID projectId, String businessName, UUID ownerUserId) {
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_scenario (id, project_id, business_name, owner_user_id)
                VALUES (?, ?, ?, ?)
                """, id, projectId, businessName, ownerUserId);
        return findScenario(projectId, id).orElseThrow();
    }

    public Optional<StoredRobotScenario> findScenario(UUID projectId, UUID scenarioId) {
        return jdbc.query("SELECT * FROM edupilot_test.test_robot_scenario WHERE project_id = ? AND id = ?",
                this::scenario, projectId, scenarioId).stream().findFirst();
    }

    public List<StoredRobotScenario> listScenarios(UUID projectId) {
        return jdbc.query("""
                SELECT * FROM edupilot_test.test_robot_scenario
                 WHERE project_id = ?
                 ORDER BY updated_at DESC, business_name, id
                """, this::scenario, projectId);
    }

    @Transactional
    public void requireActiveScenario(UUID project, UUID scenario) {
        jdbc.queryForList("SELECT id FROM edupilot_test.test_project WHERE id=? FOR UPDATE", project);
        var statuses = jdbc.queryForList("SELECT status FROM edupilot_test.test_robot_scenario WHERE project_id=? AND id=? FOR UPDATE", String.class, project, scenario);
        if (statuses.isEmpty()) throw new com.scholarmba.ai.robot.preview.PreviewException(404, "SCENARIO_NOT_FOUND");
        if (!"ACTIVE".equals(statuses.get(0))) throw new com.scholarmba.ai.robot.preview.PreviewException(409, "SCENARIO_ARCHIVED");
    }

    private void requireActiveVersionParent(UUID project, UUID version) {
        UUID scenario = findVersionById(project, version).orElseThrow(() ->
                new com.scholarmba.ai.robot.preview.PreviewException(404, "SCENARIO_VERSION_NOT_FOUND")).scenarioId();
        requireActiveScenario(project, scenario);
    }

    @Transactional
    public Optional<StoredRobotScenarioVersion> markPublishedWhileActive(UUID project, UUID version, String reference, Instant at) {
        requireActiveVersionParent(project, version);
        return markPublished(project, version, reference, at);
    }

    public Optional<StoredRobotScenario> archiveScenario(UUID projectId, UUID scenarioId) {
        int changed = jdbc.update("""
                UPDATE edupilot_test.test_robot_scenario
                   SET status = 'ARCHIVED', updated_at = CURRENT_TIMESTAMP
                 WHERE project_id = ? AND id = ? AND status = 'ACTIVE'
                """, projectId, scenarioId);
        return changed == 1 ? findScenario(projectId, scenarioId) : Optional.empty();
    }

    public StoredRobotScenarioVersion createVersion(UUID id, UUID scenarioId, UUID projectId, int versionNumber,
                                                    String businessDescription, String robotPlanJson,
                                                    String robotSource, String robotSourceSha256,
                                                    long catalogConfigurationVersion) {
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_scenario_version
                    (id, scenario_id, project_id, version_number, business_description, robot_plan,
                     robot_source, robot_source_sha256, catalog_configuration_version)
                VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?)
                """, id, scenarioId, projectId, versionNumber, businessDescription, robotPlanJson,
                robotSource, robotSourceSha256, catalogConfigurationVersion);
        return findVersion(projectId, scenarioId, versionNumber).orElseThrow();
    }

    /**
     * Normal creation path: locks the scenario identity before allocating its next version
     * number.  The unique constraint remains the final protection against a cross-node race.
     */
    @Transactional
    public StoredRobotScenarioVersion createNextVersion(UUID id, UUID scenarioId, UUID projectId,
                                                        String businessDescription, String robotPlanJson,
                                                        String robotSource, String robotSourceSha256,
                                                        long catalogConfigurationVersion) {
        // Keep the common project -> scenario lock order used by deletion and D6.
        jdbc.queryForList("SELECT id FROM edupilot_test.test_project WHERE id=? FOR UPDATE", projectId);
        // Locking this parent row serializes all version allocations, including version 1.
        boolean locked = !jdbc.query("""
                SELECT id FROM edupilot_test.test_robot_scenario
                 WHERE id = ? AND project_id = ? FOR UPDATE
                """, (rs, row) -> rs.getObject(1, UUID.class), scenarioId, projectId).isEmpty();
        if (!locked) throw new IllegalArgumentException("Scenario Robot introuvable");
        requireActiveScenario(projectId, scenarioId);
        // Re-read after acquiring the lock, so a concurrent committed version is visible.
        int versionNumber = jdbc.queryForObject("""
                UPDATE edupilot_test.test_robot_scenario
                   SET last_version_number = last_version_number + 1
                 WHERE id = ? AND project_id = ?
                RETURNING last_version_number
                """, Integer.class, scenarioId, projectId);
        return createVersion(id, scenarioId, projectId, versionNumber, businessDescription, robotPlanJson,
                robotSource, robotSourceSha256, catalogConfigurationVersion);
    }

    public Optional<StoredRobotScenarioVersion> findVersion(UUID projectId, UUID scenarioId, int versionNumber) {
        return jdbc.query("""
                SELECT * FROM edupilot_test.test_robot_scenario_version
                 WHERE project_id = ? AND scenario_id = ? AND version_number = ?
                """, this::version, projectId, scenarioId, versionNumber).stream().findFirst();
    }

    public Optional<StoredRobotScenarioVersion> findVersionById(UUID projectId, UUID versionId) {
        return jdbc.query("SELECT * FROM edupilot_test.test_robot_scenario_version WHERE project_id = ? AND id = ?",
                this::version, projectId, versionId).stream().findFirst();
    }

    public List<StoredRobotScenarioVersion> listVersions(UUID projectId, UUID scenarioId) {
        return jdbc.query("""
                SELECT * FROM edupilot_test.test_robot_scenario_version
                 WHERE project_id = ? AND scenario_id = ?
                 ORDER BY version_number DESC
                """, this::version, projectId, scenarioId);
    }

    public boolean hasDeterministicProvenance(UUID projectId, UUID versionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM edupilot_test.test_robot_scenario_provenance WHERE project_id = ? AND version_id = ?)",
                Boolean.class, projectId, versionId));
    }

    /** Legacy execution must never accept an opaque reference owned by a deterministic published version. */
    public boolean isPublishedDeterministicSuiteReference(UUID projectId, String suiteReference) {
        if (projectId == null || suiteReference == null) return false;
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                      FROM edupilot_test.test_robot_scenario_version v
                      JOIN edupilot_test.test_robot_scenario_provenance p
                        ON p.project_id = v.project_id AND p.version_id = v.id
                     WHERE v.project_id = ? AND v.publication_status = 'PUBLISHED'
                       AND v.published_suite_reference = ?
                )
                """, Boolean.class, projectId, suiteReference));
    }

    /** Publication metadata transition; source preparation uses its dedicated transactional repository. */
    public Optional<StoredRobotScenarioVersion> markPublished(UUID projectId, UUID versionId,
                                                               String suiteReference, Instant publishedAt) {
        int changed = jdbc.update("""
                UPDATE edupilot_test.test_robot_scenario_version
                   SET publication_status = 'PUBLISHED', published_suite_reference = ?, published_at = ?
                 WHERE id = ? AND project_id = ? AND publication_status = 'DRAFT'
                """, suiteReference, publishedAt.atOffset(ZoneOffset.UTC), versionId, projectId);
        return changed == 1 ? findVersionById(projectId, versionId) : Optional.empty();
    }

    public StoredRobotExecution createExecution(UUID id, UUID scenarioVersionId, UUID projectId,
                                                UUID environmentId, UUID runnerExecutionId, Instant queuedAt) {
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_execution
                    (id, scenario_version_id, project_id, environment_id, runner_execution_id, status, queued_at)
                VALUES (?, ?, ?, ?, ?, 'QUEUED', ?)
                """, id, scenarioVersionId, projectId, environmentId, runnerExecutionId,
                queuedAt.atOffset(ZoneOffset.UTC));
        return findExecution(projectId, id).orElseThrow();
    }

    /** V6 durable claim made before external Runner I/O. Duplicate keys return the original claim. */
    @Transactional
    public StoredRobotExecution claimExecution(UUID id, UUID scenarioVersionId, UUID projectId, UUID environmentId,
                                               String idempotencyKey, Instant queuedAt) {
        requireActiveVersionParent(projectId, scenarioVersionId);
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_execution
                    (id, scenario_version_id, project_id, environment_id, status, queued_at, idempotency_key)
                VALUES (?, ?, ?, ?, 'STARTING', ?, ?)
                """, id, scenarioVersionId, projectId, environmentId, queuedAt.atOffset(ZoneOffset.UTC), idempotencyKey);
        return findExecution(projectId, id).orElseThrow();
    }

    /** Creates the durable pre-Runner claim for an explicit replay and records its immutable origin. */
    @Transactional
    public StoredRobotExecution claimReplayExecution(UUID id, UUID scenarioVersionId, UUID projectId, UUID environmentId,
                                                     UUID replayedFromExecutionId, String idempotencyKey, Instant queuedAt) {
        requireActiveVersionParent(projectId, scenarioVersionId);
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_execution
                    (id, scenario_version_id, project_id, environment_id, replayed_from_execution_id,
                     status, queued_at, idempotency_key)
                VALUES (?, ?, ?, ?, ?, 'STARTING', ?, ?)
                """, id, scenarioVersionId, projectId, environmentId, replayedFromExecutionId,
                queuedAt.atOffset(ZoneOffset.UTC), idempotencyKey);
        return findExecution(projectId, id).orElseThrow();
    }

    public Optional<StoredRobotExecution> findByIdempotencyKey(UUID projectId, String key) {
        return jdbc.query("SELECT * FROM edupilot_test.test_robot_execution WHERE project_id = ? AND idempotency_key = ?",
                this::execution, projectId, key).stream().findFirst();
    }

    public Optional<StoredRobotExecution> bindRunnerExecution(UUID projectId, UUID executionId, UUID runnerExecutionId) {
        int changed = jdbc.update("""
                UPDATE edupilot_test.test_robot_execution
                   SET runner_execution_id = ?, status = 'QUEUED', updated_at = CURRENT_TIMESTAMP
                 WHERE id = ? AND project_id = ? AND status = 'STARTING' AND runner_execution_id IS NULL
                """, runnerExecutionId, executionId, projectId);
        return changed == 1 ? findExecution(projectId, executionId) : Optional.empty();
    }

    public Optional<StoredRobotExecution> markUnknown(UUID projectId, UUID executionId, String message, Instant at) {
        int changed = jdbc.update("""
                UPDATE edupilot_test.test_robot_execution
                   SET status = 'UNKNOWN', finished_at = ?, error_message = ?, updated_at = CURRENT_TIMESTAMP
                 WHERE id = ? AND project_id = ? AND status IN ('STARTING','QUEUED','RUNNING')
                """, at.atOffset(ZoneOffset.UTC), message, executionId, projectId);
        return changed == 1 ? findExecution(projectId, executionId) : Optional.empty();
    }

    /** Deterministic requests use their durable claim id as Runner id, allowing report correlation after an ambiguous HTTP response. */
    public Optional<StoredRobotExecution> markUnknownWithRunnerExecution(UUID projectId, UUID executionId,
            UUID runnerExecutionId, String message, Instant at) {
        int changed = jdbc.update("""
                UPDATE edupilot_test.test_robot_execution
                   SET status = 'UNKNOWN', runner_execution_id = COALESCE(runner_execution_id, ?),
                       finished_at = ?, error_message = ?, updated_at = CURRENT_TIMESTAMP
                 WHERE id = ? AND project_id = ? AND status IN ('STARTING','QUEUED','RUNNING')
                   AND (runner_execution_id IS NULL OR runner_execution_id = ?)
                """, runnerExecutionId, at.atOffset(ZoneOffset.UTC), message, executionId, projectId, runnerExecutionId);
        return changed == 1 ? findExecution(projectId, executionId) : Optional.empty();
    }

    public Optional<StoredRobotExecution> findExecution(UUID projectId, UUID executionId) {
        return jdbc.query("SELECT * FROM edupilot_test.test_robot_execution WHERE project_id = ? AND id = ?",
                this::execution, projectId, executionId).stream().findFirst();
    }

    public List<StoredRobotExecution> listExecutions(UUID projectId, UUID scenarioId) {
        return jdbc.query("""
                SELECT e.* FROM edupilot_test.test_robot_execution e
                  JOIN edupilot_test.test_robot_scenario_version v ON v.id = e.scenario_version_id
                 WHERE e.project_id = ? AND v.scenario_id = ?
                 ORDER BY e.queued_at DESC, e.id
                """, this::execution, projectId, scenarioId);
    }

    public long countExecutionHistory(UUID projectId, UUID scenarioId, UUID versionId, UUID environmentId,
                                      RobotExecutionStatus status, Instant from, Instant to) {
        HistoryQuery query = historyQuery(projectId, scenarioId, versionId, environmentId, status, from, to);
        return jdbc.queryForObject("SELECT COUNT(*) " + query.fromWhere(), Long.class, query.parameters().toArray());
    }

    public List<StoredRobotExecution> listExecutionHistory(UUID projectId, UUID scenarioId, UUID versionId,
                                                            UUID environmentId, RobotExecutionStatus status,
                                                            Instant from, Instant to, String sortColumn,
                                                            boolean ascending, int limit, int offset) {
        String order = switch (sortColumn) {
            case "startedAt" -> "e.started_at";
            case "finishedAt" -> "e.finished_at";
            case "status" -> "e.status";
            default -> "e.queued_at";
        };
        HistoryQuery query = historyQuery(projectId, scenarioId, versionId, environmentId, status, from, to);
        List<Object> parameters = new ArrayList<>(query.parameters());
        parameters.add(limit); parameters.add(offset);
        return jdbc.query("SELECT e.* " + query.fromWhere() + " ORDER BY " + order + (ascending ? " ASC" : " DESC")
                        + ", e.id ASC LIMIT ? OFFSET ?", this::execution, parameters.toArray());
    }

    /** One dynamic predicate set is deliberately shared by COUNT and page queries. */
    private static HistoryQuery historyQuery(UUID projectId, UUID scenarioId, UUID versionId, UUID environmentId,
                                             RobotExecutionStatus status, Instant from, Instant to) {
        StringBuilder sql = new StringBuilder("FROM edupilot_test.test_robot_execution e "
                + "JOIN edupilot_test.test_robot_scenario_version v ON v.id=e.scenario_version_id "
                + "WHERE e.project_id=?");
        List<Object> p = new ArrayList<>(); p.add(projectId);
        if (scenarioId != null) { sql.append(" AND v.scenario_id=?"); p.add(scenarioId); }
        if (versionId != null) { sql.append(" AND e.scenario_version_id=?"); p.add(versionId); }
        if (environmentId != null) { sql.append(" AND e.environment_id=?"); p.add(environmentId); }
        if (status != null) { sql.append(" AND e.status=?"); p.add(status.name()); }
        if (from != null) { sql.append(" AND e.queued_at>=?"); p.add(offset(from)); }
        if (to != null) { sql.append(" AND e.queued_at<=?"); p.add(offset(to)); }
        return new HistoryQuery(sql.toString(), p);
    }
    private record HistoryQuery(String fromWhere, List<Object> parameters) { }

    /**
     * Locks one execution row, so duplicate/out-of-order Runner callbacks are idempotent
     * only for the exact current state and cannot overwrite a terminal outcome.
     */
    @Transactional
    public StoredRobotExecution transitionExecution(UUID projectId, UUID executionId, RobotExecutionStatus target,
                                                    Instant startedAt, Instant finishedAt, Integer exitCode,
                                                    String errorMessage) {
        StoredRobotExecution current = jdbc.query("""
                SELECT * FROM edupilot_test.test_robot_execution
                 WHERE project_id = ? AND id = ? FOR UPDATE
                """, this::execution, projectId, executionId).stream().findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Execution Robot introuvable"));
        if (current.status() == target) return current;
        if (!current.status().canTransitionTo(target)) {
            throw new InvalidRobotExecutionTransitionException(current.status(), target);
        }

        Instant effectiveStarted = startedAt != null ? startedAt : current.startedAt();
        if (target == RobotExecutionStatus.RUNNING && effectiveStarted == null) {
            throw new IllegalArgumentException("Une execution RUNNING exige startedAt");
        }
        if (target.terminal() && (effectiveStarted == null || finishedAt == null)) {
            throw new IllegalArgumentException("Une execution terminale exige startedAt et finishedAt");
        }
        if (!target.terminal() && finishedAt != null) {
            throw new IllegalArgumentException("Une execution non terminale ne peut pas avoir finishedAt");
        }
        jdbc.update("""
                UPDATE edupilot_test.test_robot_execution
                   SET status = ?, started_at = ?, finished_at = ?, exit_code = ?, error_message = ?,
                       updated_at = CURRENT_TIMESTAMP
                 WHERE id = ? AND project_id = ?
                """, target.name(), offset(effectiveStarted), offset(finishedAt), exitCode, errorMessage,
                executionId, projectId);
        return findExecution(projectId, executionId).orElseThrow();
    }

    public StoredRobotExecutionReport createReport(UUID id, UUID executionId, RobotExecutionReportType reportType,
                                                   String fileReference, String sha256, long byteSize) {
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_execution_report
                    (id, execution_id, report_type, file_reference, sha256, byte_size)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, executionId, reportType.name(), fileReference, sha256, byteSize);
        return jdbc.query("SELECT * FROM edupilot_test.test_robot_execution_report WHERE id = ?", this::report, id)
                .stream().findFirst().orElseThrow();
    }

    public List<StoredRobotExecutionReport> listReports(UUID executionId) {
        return jdbc.query("""
                SELECT * FROM edupilot_test.test_robot_execution_report
                 WHERE execution_id = ? ORDER BY created_at, report_type
                """, this::report, executionId);
    }

    public Optional<StoredRobotExecutionReport> findReport(UUID executionId, RobotExecutionReportType reportType) {
        return jdbc.query("""
                SELECT * FROM edupilot_test.test_robot_execution_report
                 WHERE execution_id = ? AND report_type = ?
                """, this::report, executionId, reportType.name()).stream().findFirst();
    }

    private StoredRobotScenario scenario(ResultSet rs, int row) throws SQLException {
        return new StoredRobotScenario(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class),
                rs.getString("business_name"), RobotScenarioStatus.valueOf(rs.getString("status")),
                rs.getObject("owner_user_id", UUID.class), instant(rs, "created_at"), instant(rs, "updated_at"));
    }

    private StoredRobotScenarioVersion version(ResultSet rs, int row) throws SQLException {
        return new StoredRobotScenarioVersion(rs.getObject("id", UUID.class), rs.getObject("scenario_id", UUID.class),
                rs.getObject("project_id", UUID.class), rs.getInt("version_number"),
                rs.getString("business_description"), rs.getString("robot_plan"), rs.getString("robot_source"),
                rs.getString("robot_source_sha256"), rs.getLong("catalog_configuration_version"),
                RobotScenarioVersionPublicationStatus.valueOf(rs.getString("publication_status")),
                rs.getString("published_suite_reference"), instant(rs, "published_at"), instant(rs, "created_at"));
    }

    private StoredRobotExecution execution(ResultSet rs, int row) throws SQLException {
        return new StoredRobotExecution(rs.getObject("id", UUID.class), rs.getObject("scenario_version_id", UUID.class),
                rs.getObject("project_id", UUID.class), rs.getObject("environment_id", UUID.class),
                rs.getObject("runner_execution_id", UUID.class), RobotExecutionStatus.valueOf(rs.getString("status")),
                instant(rs, "queued_at"), instant(rs, "started_at"), instant(rs, "finished_at"),
                rs.getObject("exit_code", Integer.class), rs.getString("error_message"),
                instant(rs, "created_at"), instant(rs, "updated_at"),
                rs.getObject("replayed_from_execution_id", UUID.class));
    }

    private StoredRobotExecutionReport report(ResultSet rs, int row) throws SQLException {
        return new StoredRobotExecutionReport(rs.getObject("id", UUID.class), rs.getObject("execution_id", UUID.class),
                RobotExecutionReportType.valueOf(rs.getString("report_type")), rs.getString("file_reference"),
                rs.getString("sha256"), rs.getLong("byte_size"), instant(rs, "created_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static Object offset(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
