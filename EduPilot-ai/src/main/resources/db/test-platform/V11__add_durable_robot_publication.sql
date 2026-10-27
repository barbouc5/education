-- One durable intent per deterministic version. No historical data is rewritten.
CREATE TABLE edupilot_test.test_robot_publication_operation (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL,
    scenario_id UUID NOT NULL,
    version_id UUID NOT NULL UNIQUE,
    reservation JSONB NOT NULL CHECK (jsonb_typeof(reservation) = 'object'),
    integrity_hash CHAR(64) NOT NULL CHECK (integrity_hash ~ '^[0-9a-f]{64}$'),
    state VARCHAR(20) NOT NULL CHECK (state IN ('RESERVED', 'ARTIFACT_READY', 'PUBLISHED')),
    published_at TIMESTAMPTZ,
    CHECK ((state = 'PUBLISHED') = (published_at IS NOT NULL)),
    FOREIGN KEY (version_id) REFERENCES edupilot_test.test_robot_source_preparation(version_id),
    FOREIGN KEY (version_id, project_id) REFERENCES edupilot_test.test_robot_scenario_provenance(version_id, project_id),
    FOREIGN KEY (scenario_id, project_id) REFERENCES edupilot_test.test_robot_scenario(id, project_id)
);

CREATE FUNCTION edupilot_test.protect_robot_publication_operation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Publication operations cannot be deleted' USING ERRCODE = '55000';
    END IF;
    IF (to_jsonb(NEW) - 'state' - 'published_at') IS DISTINCT FROM (to_jsonb(OLD) - 'state' - 'published_at')
       OR NOT ((OLD.state = 'RESERVED' AND NEW.state = 'ARTIFACT_READY')
            OR (OLD.state = 'ARTIFACT_READY' AND NEW.state = 'PUBLISHED')) THEN
        RAISE EXCEPTION 'Invalid publication operation transition' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER test_robot_publication_operation_protected BEFORE UPDATE OR DELETE
ON edupilot_test.test_robot_publication_operation FOR EACH ROW
EXECUTE FUNCTION edupilot_test.protect_robot_publication_operation();

-- Deferred checks bind the two final transitions in the same PostgreSQL commit.
CREATE FUNCTION edupilot_test.check_robot_publication_consistency()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE v edupilot_test.test_robot_scenario_version; o edupilot_test.test_robot_publication_operation;
BEGIN
    IF TG_TABLE_NAME = 'test_robot_scenario_version' THEN
        SELECT * INTO v FROM edupilot_test.test_robot_scenario_version WHERE id = NEW.id;
    ELSE
        SELECT * INTO v FROM edupilot_test.test_robot_scenario_version WHERE id = NEW.version_id;
    END IF;
    SELECT * INTO o FROM edupilot_test.test_robot_publication_operation WHERE version_id = v.id;
    IF (v.publication_status = 'PUBLISHED' AND EXISTS
            (SELECT 1 FROM edupilot_test.test_robot_scenario_provenance WHERE version_id = v.id))
       OR o.state = 'PUBLISHED' THEN
        IF o.id IS NULL OR o.state <> 'PUBLISHED' OR v.publication_status <> 'PUBLISHED'
           OR o.project_id <> v.project_id OR o.scenario_id <> v.scenario_id
           OR o.reservation->>'fileName' IS DISTINCT FROM v.published_suite_reference
           OR o.reservation->>'sourceSha256' IS DISTINCT FROM v.robot_source_sha256::text
           OR o.published_at IS DISTINCT FROM v.published_at THEN
            RAISE EXCEPTION 'Deterministic publication requires atomic finalization' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER test_robot_publication_operation_consistent
AFTER INSERT OR UPDATE ON edupilot_test.test_robot_publication_operation
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION edupilot_test.check_robot_publication_consistency();
CREATE CONSTRAINT TRIGGER test_robot_version_publication_consistent
AFTER INSERT OR UPDATE ON edupilot_test.test_robot_scenario_version
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION edupilot_test.check_robot_publication_consistency();
