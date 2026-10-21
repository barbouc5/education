CREATE TABLE edupilot_test.test_project_robot_resource_certification (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES edupilot_test.test_project(id) ON DELETE RESTRICT,
    configuration_version BIGINT NOT NULL CHECK (configuration_version > 0),
    manifest_hash CHAR(64) NOT NULL CHECK (manifest_hash ~ '^[0-9a-f]{64}$'),
    runner_id VARCHAR(120) NOT NULL,
    verifier_version VARCHAR(40) NOT NULL,
    image_digest VARCHAR(200) NOT NULL,
    key_id VARCHAR(120) NOT NULL,
    verified_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    nonce VARCHAR(256) NOT NULL,
    attestation_hash CHAR(64) NOT NULL CHECK (attestation_hash ~ '^[0-9a-f]{64}$'),
    signature TEXT NOT NULL,
    report JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT certification_dates_valid CHECK (expires_at > verified_at),
    CONSTRAINT certification_nonce_unique UNIQUE (runner_id, nonce),
    CONSTRAINT certification_attestation_unique UNIQUE (attestation_hash)
);

CREATE INDEX test_project_robot_resource_certification_current_idx
    ON edupilot_test.test_project_robot_resource_certification(project_id, configuration_version, expires_at DESC);
