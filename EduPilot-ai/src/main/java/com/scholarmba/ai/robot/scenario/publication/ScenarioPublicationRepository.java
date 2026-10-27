package com.scholarmba.ai.robot.scenario.publication;

import com.scholarmba.ai.robot.preview.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import static com.scholarmba.ai.robot.scenario.publication.PublicationContracts.*;

@Repository
public class ScenarioPublicationRepository {
    private final JdbcTemplate jdbc;
    private final PreviewCodec codec;
    public ScenarioPublicationRepository(JdbcTemplate jdbc, PreviewCodec codec) { this.jdbc = jdbc; this.codec = codec; }
    // Caller has already locked project/resources/scenario/version/provenance/audits, in that order.
    public Optional<Operation> find(UUID project, UUID version) {
        return jdbc.query("SELECT * FROM edupilot_test.test_robot_publication_operation WHERE project_id = ? AND version_id = ?",
                (rs,n) -> {
                    var r = codec.decode(rs.getString("reservation"), Reservation.class);
                    if (!codec.hash(r).equals(rs.getString("integrity_hash")) || !r.id().equals(rs.getObject("id", UUID.class))
                            || !r.projectId().equals(project) || !r.versionId().equals(version)
                            || !r.scenarioId().equals(rs.getObject("scenario_id", UUID.class)))
                        throw new PreviewException(409, "PUBLICATION_OPERATION_INTEGRITY_INVALID");
                    var at = rs.getTimestamp("published_at");
                    return new Operation(r, State.valueOf(rs.getString("state")), at == null ? null : at.toInstant());
                }, project, version).stream().findFirst();
    }
    public Operation insert(Reservation r) {
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_publication_operation
                (id, project_id, scenario_id, version_id, reservation, integrity_hash, state)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?, 'RESERVED')
                """, r.id(), r.projectId(), r.scenarioId(), r.versionId(), codec.encode(r), codec.hash(r));
        return new Operation(r, State.RESERVED, null);
    }
    public void artifactReady(UUID id) {
        jdbc.update("UPDATE edupilot_test.test_robot_publication_operation SET state = 'ARTIFACT_READY' WHERE id = ? AND state = 'RESERVED'", id);
    }
    public void complete(UUID id, Instant at) {
        if (jdbc.update("UPDATE edupilot_test.test_robot_publication_operation SET state = 'PUBLISHED', published_at = ? WHERE id = ? AND state = 'ARTIFACT_READY'",
                at.atOffset(ZoneOffset.UTC), id) != 1) throw new PreviewException(409, "PUBLICATION_STATE_CONFLICT");
    }
}
