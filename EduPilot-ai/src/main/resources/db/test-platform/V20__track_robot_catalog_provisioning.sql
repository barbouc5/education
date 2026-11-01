-- Configuration only: no existing project, proof or certification is modified.
CREATE TABLE edupilot_test.test_project_robot_provisioning (
    project_id UUID PRIMARY KEY REFERENCES edupilot_test.test_project(id) ON DELETE CASCADE,
    configuration_version BIGINT NOT NULL,
    state VARCHAR(30) NOT NULL DEFAULT 'PENDING'
        CHECK (state IN ('PENDING', 'READY', 'BLOCKED', 'REVIEW_REQUIRED')),
    diagnostic VARCHAR(120),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
