-- PostgreSQL regular-expression repetition bounds reject the V5 {0,511}
-- quantifier. Keep the same allow-list and enforce the maximum separately.
ALTER TABLE edupilot_test.test_robot_execution_report
    DROP CONSTRAINT test_robot_execution_report_reference_safe;

ALTER TABLE edupilot_test.test_robot_execution_report
    ADD CONSTRAINT test_robot_execution_report_reference_safe CHECK (
        char_length(file_reference) BETWEEN 1 AND 512
        AND file_reference ~ '^[A-Za-z0-9][A-Za-z0-9._/-]*$'
        AND file_reference !~ '(^|/)[.][.](/|$)'
        AND position(chr(92) IN file_reference) = 0
    );
