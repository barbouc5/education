-- A replay is a new execution.  Its optional origin is immutable historical evidence
-- and must remain in the same project; no replay relation is ever cascaded away.
ALTER TABLE edupilot_test.test_robot_execution
    ADD COLUMN replayed_from_execution_id UUID;

-- PostgreSQL requires an explicit unique key for the composite self-reference.
ALTER TABLE edupilot_test.test_robot_execution
    ADD CONSTRAINT test_robot_execution_id_project_unique UNIQUE (id, project_id),
    ADD CONSTRAINT test_robot_execution_replayed_from_project_fk
        FOREIGN KEY (replayed_from_execution_id, project_id)
        REFERENCES edupilot_test.test_robot_execution (id, project_id)
        ON DELETE RESTRICT,
    ADD CONSTRAINT test_robot_execution_replayed_from_not_self
        CHECK (replayed_from_execution_id IS NULL OR replayed_from_execution_id <> id);

CREATE INDEX test_robot_execution_replayed_from_idx
    ON edupilot_test.test_robot_execution (project_id, replayed_from_execution_id, queued_at DESC)
    WHERE replayed_from_execution_id IS NOT NULL;
