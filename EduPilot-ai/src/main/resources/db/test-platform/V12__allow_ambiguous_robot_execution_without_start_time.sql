-- UNKNOWN records an ambiguous start/result. The Runner may have accepted a request
-- without returning a trustworthy started_at, so preserve the queued timestamp and
-- allow a terminal timestamp without fabricating a Runner start time.
-- All other statuses retain the original V5 ordering rule.
ALTER TABLE edupilot_test.test_robot_execution
    DROP CONSTRAINT test_robot_execution_time_order;

ALTER TABLE edupilot_test.test_robot_execution
    ADD CONSTRAINT test_robot_execution_time_order CHECK (
        (started_at IS NULL OR started_at >= queued_at)
        AND (
            (status = 'UNKNOWN'
                AND finished_at IS NOT NULL
                AND finished_at >= queued_at
                AND (started_at IS NULL OR finished_at >= started_at))
            OR
            (status <> 'UNKNOWN'
                AND (finished_at IS NULL
                    OR (started_at IS NOT NULL AND finished_at >= started_at)))
        )
    );
