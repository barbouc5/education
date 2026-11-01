-- Preserve every immutable preparation when the content of a DRAFT changes.
ALTER TABLE edupilot_test.test_robot_publication_operation
    DROP CONSTRAINT test_robot_publication_operation_version_id_fkey;
ALTER TABLE edupilot_test.test_robot_source_preparation DROP CONSTRAINT test_robot_source_preparation_pkey;
ALTER TABLE edupilot_test.test_robot_source_preparation ADD PRIMARY KEY (version_id, content_hash);

-- Replaces the old version-only FK. Preparations cannot be updated/deleted (V10).
-- Legacy reservations retain their original version-only guarantee; current V11
-- reservations also bind the exact content hash, project and scenario.
CREATE FUNCTION edupilot_test.check_robot_publication_preparation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM edupilot_test.test_robot_source_preparation p
        WHERE p.version_id=NEW.version_id AND p.project_id=NEW.project_id AND p.scenario_id=NEW.scenario_id
          AND (NOT (NEW.reservation ? 'contentHash') OR p.content_hash=NEW.reservation->>'contentHash')) THEN
        RAISE EXCEPTION 'Publication requires its immutable content preparation' USING ERRCODE='23503';
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER test_robot_publication_preparation_reference
AFTER INSERT OR UPDATE ON edupilot_test.test_robot_publication_operation
DEFERRABLE INITIALLY IMMEDIATE FOR EACH ROW
EXECUTE FUNCTION edupilot_test.check_robot_publication_preparation();

CREATE TABLE edupilot_test.test_robot_structured_edit (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL,
    scenario_id UUID NOT NULL,
    version_id UUID NOT NULL,
    source_version_id UUID NOT NULL,
    operation VARCHAR(30) NOT NULL CHECK (operation IN ('DERIVED_STRUCTURED', 'STRUCTURED_EDIT')),
    actor_id UUID NOT NULL,
    actor_origin VARCHAR(20) NOT NULL CHECK (actor_origin IN ('SIMULATED', 'AUTHENTICATED')),
    idempotency_key VARCHAR(128) NOT NULL CHECK (btrim(idempotency_key) <> ''),
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    previous_content_hash CHAR(64) NOT NULL CHECK (previous_content_hash ~ '^[0-9a-f]{64}$'),
    preview_id UUID NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (project_id, actor_id, actor_origin, idempotency_key),
    FOREIGN KEY (version_id, project_id) REFERENCES edupilot_test.test_robot_scenario_version(id, project_id),
    FOREIGN KEY (source_version_id, project_id) REFERENCES edupilot_test.test_robot_scenario_version(id, project_id),
    FOREIGN KEY (scenario_id, project_id) REFERENCES edupilot_test.test_robot_scenario(id, project_id),
    FOREIGN KEY (preview_id, project_id) REFERENCES edupilot_test.test_robot_plan_preview(id, project_id)
);
CREATE TRIGGER test_robot_structured_edit_immutable BEFORE UPDATE OR DELETE
ON edupilot_test.test_robot_structured_edit FOR EACH ROW
EXECUTE FUNCTION edupilot_test.prevent_robot_preparation_audit_mutation();
