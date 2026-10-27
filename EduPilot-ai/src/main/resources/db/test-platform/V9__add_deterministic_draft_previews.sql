-- Additive support for deterministic DRAFTs. Historical DRAFTs may retain their source.
ALTER TABLE edupilot_test.test_robot_scenario_version
    ALTER COLUMN robot_source DROP NOT NULL,
    ALTER COLUMN robot_source_sha256 DROP NOT NULL;

ALTER TABLE edupilot_test.test_robot_scenario_version ADD CONSTRAINT test_robot_version_source_pair CHECK (
    (robot_source IS NULL AND robot_source_sha256 IS NULL AND publication_status = 'DRAFT')
    OR (robot_source IS NOT NULL AND robot_source_sha256 IS NOT NULL)
);

CREATE TABLE edupilot_test.test_robot_plan_preview (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES edupilot_test.test_project(id) ON DELETE RESTRICT,
    actor_id UUID NOT NULL,
    actor_origin VARCHAR(20) NOT NULL CHECK (actor_origin IN ('SIMULATED', 'AUTHENTICATED')),
    expires_at TIMESTAMPTZ NOT NULL,
    evidence JSONB NOT NULL CHECK (jsonb_typeof(evidence) = 'object'),
    integrity_hash CHAR(64) NOT NULL CHECK (integrity_hash ~ '^[0-9a-f]{64}$'),
    request_hash CHAR(64) CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    scenario_id UUID,
    version_id UUID,
    consumed_at TIMESTAMPTZ,
    UNIQUE (id, project_id),
    FOREIGN KEY (scenario_id, project_id) REFERENCES edupilot_test.test_robot_scenario(id, project_id),
    FOREIGN KEY (version_id, project_id) REFERENCES edupilot_test.test_robot_scenario_version(id, project_id),
    CHECK ((consumed_at IS NULL AND request_hash IS NULL AND scenario_id IS NULL AND version_id IS NULL)
       OR (consumed_at IS NOT NULL AND request_hash IS NOT NULL AND scenario_id IS NOT NULL AND version_id IS NOT NULL))
);
CREATE INDEX test_robot_plan_preview_expiry_idx ON edupilot_test.test_robot_plan_preview(expires_at) WHERE consumed_at IS NULL;

CREATE TABLE edupilot_test.test_robot_scenario_provenance (
    version_id UUID PRIMARY KEY,
    project_id UUID NOT NULL,
    preview_id UUID NOT NULL UNIQUE,
    actor_id UUID NOT NULL,
    actor_origin VARCHAR(20) NOT NULL CHECK (actor_origin IN ('SIMULATED', 'AUTHENTICATED')),
    evidence JSONB NOT NULL CHECK (jsonb_typeof(evidence) = 'object'),
    integrity_hash CHAR(64) NOT NULL CHECK (integrity_hash ~ '^[0-9a-f]{64}$'),
    FOREIGN KEY (version_id, project_id) REFERENCES edupilot_test.test_robot_scenario_version(id, project_id),
    FOREIGN KEY (preview_id, project_id) REFERENCES edupilot_test.test_robot_plan_preview(id, project_id)
);
