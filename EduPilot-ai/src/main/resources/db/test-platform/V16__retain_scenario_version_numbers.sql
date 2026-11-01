-- Deleting a disposable DRAFT must never allow its number to be reused.
ALTER TABLE edupilot_test.test_robot_scenario
    ADD COLUMN last_version_number INTEGER NOT NULL DEFAULT 0 CHECK (last_version_number >= 0);
UPDATE edupilot_test.test_robot_scenario s SET last_version_number =
    (SELECT COALESCE(MAX(v.version_number), 0) FROM edupilot_test.test_robot_scenario_version v WHERE v.scenario_id=s.id);
CREATE FUNCTION edupilot_test.retain_robot_version_number() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE edupilot_test.test_robot_scenario
       SET last_version_number = GREATEST(last_version_number, NEW.version_number)
     WHERE id=NEW.scenario_id AND project_id=NEW.project_id;
    RETURN NEW;
END;
$$;
CREATE TRIGGER test_robot_version_number_retained BEFORE INSERT
ON edupilot_test.test_robot_scenario_version FOR EACH ROW
EXECUTE FUNCTION edupilot_test.retain_robot_version_number();
