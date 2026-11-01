-- New ancestry only: no changes to historical versions, proofs, counters or audits.
CREATE TABLE edupilot_test.test_robot_scenario_version_lineage (
    version_id UUID PRIMARY KEY,
    project_id UUID NOT NULL,
    scenario_id UUID NOT NULL,
    base_version_id UUID NOT NULL,
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (version_id <> base_version_id),
    FOREIGN KEY (version_id, project_id) REFERENCES edupilot_test.test_robot_scenario_version(id, project_id) ON DELETE RESTRICT,
    FOREIGN KEY (base_version_id, project_id) REFERENCES edupilot_test.test_robot_scenario_version(id, project_id) ON DELETE RESTRICT,
    FOREIGN KEY (scenario_id, project_id) REFERENCES edupilot_test.test_robot_scenario(id, project_id) ON DELETE RESTRICT
);
CREATE INDEX test_robot_version_lineage_base_idx
    ON edupilot_test.test_robot_scenario_version_lineage(base_version_id);

CREATE FUNCTION edupilot_test.protect_robot_version_lineage()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'Robot version lineage is immutable' USING ERRCODE = '55000';
    END IF;
    -- Both scoped versions must belong to the same scenario, and ancestry must point backwards.
    -- The application already holds the project/scenario/base locks; no inverted lock acquisition.
    IF NOT EXISTS (
        SELECT 1 FROM edupilot_test.test_robot_scenario_version child
        JOIN edupilot_test.test_robot_scenario_version base
          ON base.id = NEW.base_version_id AND base.project_id = NEW.project_id
        WHERE child.id = NEW.version_id AND child.project_id = NEW.project_id
          AND child.scenario_id = NEW.scenario_id AND base.scenario_id = NEW.scenario_id
          AND base.version_number < child.version_number
    ) THEN
        RAISE EXCEPTION 'Invalid Robot version ancestry' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER test_robot_version_lineage_protected
BEFORE INSERT OR UPDATE OR DELETE ON edupilot_test.test_robot_scenario_version_lineage
FOR EACH ROW EXECUTE FUNCTION edupilot_test.protect_robot_version_lineage();
