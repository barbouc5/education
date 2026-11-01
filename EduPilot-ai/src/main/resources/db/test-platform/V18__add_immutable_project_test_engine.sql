-- Existing projects and legacy clients keep their Robot lifecycle and configuration unchanged.
ALTER TABLE edupilot_test.test_project
    ADD COLUMN test_engine VARCHAR(40) NOT NULL DEFAULT 'ROBOT_FRAMEWORK',
    ADD CONSTRAINT ck_test_project_supported_engine CHECK (test_engine IN ('ROBOT_FRAMEWORK'));

-- An engine is an identity choice, not an administrative or Robot configuration revision.
CREATE FUNCTION edupilot_test.prevent_project_test_engine_change()
RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.test_engine IS DISTINCT FROM OLD.test_engine THEN
        RAISE EXCEPTION 'Project test engine is immutable'
            USING ERRCODE = '23514', CONSTRAINT = 'ck_test_project_engine_immutable';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_test_project_engine_immutable
    BEFORE UPDATE OF test_engine ON edupilot_test.test_project
    FOR EACH ROW EXECUTE FUNCTION edupilot_test.prevent_project_test_engine_change();
