ALTER TABLE edupilot_test.test_robot_execution
    ADD COLUMN idempotency_key VARCHAR(128),
    ALTER COLUMN runner_execution_id DROP NOT NULL;

ALTER TABLE edupilot_test.test_robot_execution
    ADD CONSTRAINT test_robot_execution_idempotency_key_not_blank
        CHECK (idempotency_key IS NULL OR btrim(idempotency_key) <> ''),
    ADD CONSTRAINT test_robot_execution_idempotency_unique UNIQUE (project_id, idempotency_key);

ALTER TABLE edupilot_test.test_robot_execution
    DROP CONSTRAINT test_robot_execution_status,
    DROP CONSTRAINT test_robot_execution_terminal_fields;

ALTER TABLE edupilot_test.test_robot_execution
    ADD CONSTRAINT test_robot_execution_status
        CHECK (status IN ('STARTING', 'QUEUED', 'RUNNING', 'PASSED', 'FAILED', 'ERROR', 'TIMED_OUT', 'UNKNOWN')),
    ADD CONSTRAINT test_robot_execution_terminal_fields CHECK (
        (status IN ('STARTING', 'QUEUED', 'RUNNING') AND finished_at IS NULL)
        OR (status IN ('PASSED', 'FAILED', 'ERROR', 'TIMED_OUT', 'UNKNOWN') AND finished_at IS NOT NULL)
    );
