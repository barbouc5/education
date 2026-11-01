package com.scholarmba.ai.robot.scenario.preparation;

import com.scholarmba.ai.project.security.ActorIdentity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.ZoneOffset;
import java.util.*;
import static com.scholarmba.ai.robot.scenario.preparation.PreparationContracts.*;

@Repository
public class ScenarioPreparationRepository {
    private final JdbcTemplate jdbc;
    public ScenarioPreparationRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    public void lockScenarioAndVersion(UUID project, UUID scenario, UUID version) {
        if (jdbc.query("SELECT id FROM edupilot_test.test_robot_scenario WHERE project_id = ? AND id = ? FOR UPDATE",
                (rs,n) -> rs.getObject(1, UUID.class), project, scenario).isEmpty())
            throw new com.scholarmba.ai.robot.preview.PreviewException(404, "SCENARIO_NOT_FOUND");
        if (jdbc.query("SELECT id FROM edupilot_test.test_robot_scenario_version WHERE project_id = ? AND scenario_id = ? AND id = ? FOR UPDATE",
                (rs,n) -> rs.getObject(1, UUID.class), project, scenario, version).isEmpty())
            throw new com.scholarmba.ai.robot.preview.PreviewException(404, "SCENARIO_VERSION_NOT_FOUND");
    }
    public boolean hasUncompiledWork(UUID project, UUID version) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM edupilot_test.test_robot_finalization_work WHERE project_id=? AND version_id=? AND (compiled_revision IS NULL OR compiled_revision<>revision))", Boolean.class, project, version));
    }
    public Optional<Provenance> provenance(UUID project, UUID version) {
        return jdbc.query("""
                SELECT p.*, v.scenario_id AS consumed_scenario_id, v.version_id AS consumed_version_id,
                       v.consumed_at, v.integrity_hash AS preview_hash, v.expires_at AS preview_expires_at,
                       v.request_hash AS preview_request_hash
                FROM edupilot_test.test_robot_scenario_provenance p
                JOIN edupilot_test.test_robot_plan_preview v ON v.id = p.preview_id AND v.project_id = p.project_id
                WHERE p.project_id = ? AND p.version_id = ? FOR SHARE OF p, v
                """, (rs,n) -> new Provenance(uuid(rs,"version_id"), uuid(rs,"project_id"), uuid(rs,"preview_id"), actor(rs),
                rs.getString("evidence"), rs.getString("integrity_hash"), uuid(rs,"consumed_scenario_id"), uuid(rs,"consumed_version_id"),
                rs.getTimestamp("consumed_at") == null ? null : rs.getTimestamp("consumed_at").toInstant(), rs.getString("preview_hash"),
                rs.getTimestamp("preview_expires_at").toInstant(), rs.getString("preview_request_hash")), project, version)
                .stream().findFirst();
    }
    public Optional<ValidationRow> validationByKey(UUID project, ActorIdentity actor, String key) {
        return jdbc.query("SELECT * FROM edupilot_test.test_robot_business_validation WHERE project_id = ? AND actor_id = ? AND actor_origin = ? AND idempotency_key = ? FOR SHARE",
                this::validation, project, actor.id(), actor.origin().name(), key).stream().findFirst();
    }
    public Optional<ValidationRow> validation(UUID project, UUID version, UUID id) {
        return jdbc.query("SELECT * FROM edupilot_test.test_robot_business_validation WHERE project_id = ? AND version_id = ? AND id = ? FOR SHARE",
                this::validation, project, version, id).stream().findFirst();
    }
    /** Archive audit listing; ordering is independent of the current catalogue and preview TTL. */
    public List<ValidationRow> validations(UUID project, UUID version) {
        return jdbc.query("SELECT * FROM edupilot_test.test_robot_business_validation WHERE project_id = ? AND version_id = ? ORDER BY validated_at, id FOR SHARE",
                this::validation, project, version);
    }
    public void insertValidation(BusinessValidation v, String integrityHash) {
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_business_validation
                (id, project_id, scenario_id, version_id, content_hash, actor_id, actor_origin, idempotency_key, request_hash, validated_at, integrity_hash)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, v.id(), v.projectId(), v.scenarioId(), v.versionId(), v.contentHash(), v.actor().id(), v.actor().origin().name(),
                v.idempotencyKey(), v.requestHash(), v.validatedAt().atOffset(ZoneOffset.UTC), integrityHash);
    }
    public Optional<PreparationRow> preparation(UUID project, UUID version) {
        return preparation(project, version, null);
    }
    /** A new content revision never reuses the preparation of an earlier revision. */
    public Optional<PreparationRow> preparation(UUID project, UUID version, String contentHash) {
        return jdbc.query("""
                SELECT p.* FROM edupilot_test.test_robot_source_preparation p
                JOIN edupilot_test.test_robot_scenario_version v ON v.id=p.version_id AND v.project_id=p.project_id
                WHERE p.project_id = ? AND p.version_id = ?
                  AND ((CAST(? AS text) IS NOT NULL AND p.content_hash=?)
                    OR (CAST(? AS text) IS NULL AND p.source_sha256=v.robot_source_sha256))
                ORDER BY p.prepared_at DESC, p.content_hash LIMIT 1 FOR SHARE OF p
                """,
                (rs,n) -> new PreparationRow(new SourcePreparation(uuid(rs,"project_id"), uuid(rs,"scenario_id"), uuid(rs,"version_id"), uuid(rs,"validation_id"),
                rs.getString("content_hash"), actor(rs), rs.getString("request_hash"), rs.getString("source_sha256"), rs.getLong("source_bytes"),
                rs.getString("generator_version"), rs.getString("certification_hash"), rs.getTimestamp("prepared_at").toInstant()), rs.getString("integrity_hash")), project, version, contentHash, contentHash, contentHash)
                .stream().findFirst();
    }
    public void attachSource(UUID project, UUID version, String source, String hash) {
        if (jdbc.update("""
                UPDATE edupilot_test.test_robot_scenario_version SET robot_source = ?, robot_source_sha256 = ?
                WHERE project_id = ? AND id = ? AND publication_status = 'DRAFT' AND robot_source IS NULL AND robot_source_sha256 IS NULL
                """, source, hash, project, version) != 1)
            throw new com.scholarmba.ai.robot.preview.PreviewException(409, "SCENARIO_SOURCE_CONFLICT");
    }
    public void insertPreparation(SourcePreparation p, String integrityHash) {
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_source_preparation
                (project_id, scenario_id, version_id, validation_id, content_hash, actor_id, actor_origin, request_hash,
                 source_sha256, source_bytes, generator_version, certification_hash, prepared_at, integrity_hash)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, p.projectId(), p.scenarioId(), p.versionId(), p.validationId(), p.contentHash(), p.actor().id(), p.actor().origin().name(),
                p.requestHash(), p.sourceSha256(), p.sourceBytes(), p.generatorVersion(), p.certificationHash(), p.preparedAt().atOffset(ZoneOffset.UTC), integrityHash);
    }
    private ValidationRow validation(ResultSet rs, int row) throws SQLException {
        return new ValidationRow(new BusinessValidation(uuid(rs,"id"), uuid(rs,"project_id"), uuid(rs,"scenario_id"), uuid(rs,"version_id"), rs.getString("content_hash"),
                actor(rs), rs.getString("idempotency_key"), rs.getString("request_hash"), rs.getTimestamp("validated_at").toInstant()), rs.getString("integrity_hash"));
    }
    private static UUID uuid(ResultSet rs, String name) throws SQLException { return rs.getObject(name, UUID.class); }
    private static ActorIdentity actor(ResultSet rs) throws SQLException {
        return new ActorIdentity(uuid(rs,"actor_id"), ActorIdentity.Origin.valueOf(rs.getString("actor_origin")));
    }
}
