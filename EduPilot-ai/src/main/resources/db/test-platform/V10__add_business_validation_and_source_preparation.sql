-- Additive audit for deterministic DRAFTs only. Historical versions remain untouched.
ALTER TABLE edupilot_test.test_robot_scenario_provenance
    ADD CONSTRAINT test_robot_provenance_version_project UNIQUE (version_id, project_id);

CREATE TABLE edupilot_test.test_robot_business_validation (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL,
    scenario_id UUID NOT NULL,
    version_id UUID NOT NULL,
    content_hash CHAR(64) NOT NULL CHECK (content_hash ~ '^[0-9a-f]{64}$'),
    actor_id UUID NOT NULL,
    actor_origin VARCHAR(20) NOT NULL CHECK (actor_origin IN ('SIMULATED', 'AUTHENTICATED')),
    idempotency_key VARCHAR(128) NOT NULL CHECK (btrim(idempotency_key) <> ''),
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    validated_at TIMESTAMPTZ NOT NULL,
    integrity_hash CHAR(64) NOT NULL CHECK (integrity_hash ~ '^[0-9a-f]{64}$'),
    UNIQUE (id, version_id, project_id),
    UNIQUE (project_id, actor_id, actor_origin, idempotency_key),
    FOREIGN KEY (scenario_id, project_id) REFERENCES edupilot_test.test_robot_scenario(id, project_id),
    FOREIGN KEY (version_id, project_id) REFERENCES edupilot_test.test_robot_scenario_provenance(version_id, project_id)
);

CREATE TABLE edupilot_test.test_robot_source_preparation (
    version_id UUID PRIMARY KEY,
    project_id UUID NOT NULL,
    scenario_id UUID NOT NULL,
    validation_id UUID NOT NULL,
    content_hash CHAR(64) NOT NULL CHECK (content_hash ~ '^[0-9a-f]{64}$'),
    actor_id UUID NOT NULL,
    actor_origin VARCHAR(20) NOT NULL CHECK (actor_origin IN ('SIMULATED', 'AUTHENTICATED')),
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    source_sha256 CHAR(64) NOT NULL CHECK (source_sha256 ~ '^[0-9a-f]{64}$'),
    source_bytes BIGINT NOT NULL CHECK (source_bytes > 0),
    generator_version VARCHAR(40) NOT NULL CHECK (btrim(generator_version) <> ''),
    certification_hash CHAR(64) NOT NULL CHECK (certification_hash ~ '^[0-9a-f]{64}$'),
    prepared_at TIMESTAMPTZ NOT NULL,
    integrity_hash CHAR(64) NOT NULL CHECK (integrity_hash ~ '^[0-9a-f]{64}$'),
    FOREIGN KEY (validation_id, version_id, project_id) REFERENCES edupilot_test.test_robot_business_validation(id, version_id, project_id),
    FOREIGN KEY (scenario_id, project_id) REFERENCES edupilot_test.test_robot_scenario(id, project_id)
);

CREATE FUNCTION edupilot_test.prevent_robot_preparation_audit_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Robot business validation and preparation audit are immutable' USING ERRCODE = '55000';
END;
$$;
CREATE TRIGGER test_robot_business_validation_immutable
BEFORE UPDATE OR DELETE ON edupilot_test.test_robot_business_validation
FOR EACH ROW EXECUTE FUNCTION edupilot_test.prevent_robot_preparation_audit_mutation();
CREATE TRIGGER test_robot_source_preparation_immutable
BEFORE UPDATE OR DELETE ON edupilot_test.test_robot_source_preparation
FOR EACH ROW EXECUTE FUNCTION edupilot_test.prevent_robot_preparation_audit_mutation();
