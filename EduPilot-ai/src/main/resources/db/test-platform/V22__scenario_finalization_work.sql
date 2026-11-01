-- Working content is deliberately separate from admissible RobotPlan/provenance.
CREATE TABLE edupilot_test.test_robot_finalization_work (
    version_id uuid PRIMARY KEY REFERENCES edupilot_test.test_robot_scenario_version(id) ON DELETE CASCADE,
    project_id uuid NOT NULL REFERENCES edupilot_test.test_project(id),
    revision bigint NOT NULL CHECK (revision > 0),
    document jsonb NOT NULL,
    compiled_revision bigint,
    catalog_hash text NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY(version_id,project_id) REFERENCES edupilot_test.test_robot_scenario_version(id,project_id) ON DELETE CASCADE
);
CREATE TABLE edupilot_test.test_robot_finalization_history (
    id uuid PRIMARY KEY,
    version_id uuid NOT NULL REFERENCES edupilot_test.test_robot_scenario_version(id) ON DELETE CASCADE,
    project_id uuid NOT NULL REFERENCES edupilot_test.test_project(id),
    revision bigint NOT NULL,
    actor_id uuid NOT NULL,
    actor_origin text NOT NULL,
    document jsonb NOT NULL,
    operation varchar(30) NOT NULL,
    previous_preview_id uuid REFERENCES edupilot_test.test_robot_plan_preview(id) ON DELETE SET NULL,
    previous_integrity_hash text,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(version_id, revision),
    FOREIGN KEY(version_id,project_id) REFERENCES edupilot_test.test_robot_scenario_version(id,project_id) ON DELETE CASCADE
);
CREATE TABLE edupilot_test.test_robot_finalization_proposal (
    id uuid PRIMARY KEY,
    version_id uuid NOT NULL REFERENCES edupilot_test.test_robot_scenario_version(id) ON DELETE CASCADE,
    project_id uuid NOT NULL REFERENCES edupilot_test.test_project(id),
    revision bigint NOT NULL,
    edit_token text NOT NULL,
    document jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY(version_id,project_id) REFERENCES edupilot_test.test_robot_scenario_version(id,project_id) ON DELETE CASCADE
);
-- All publishing routes, including historical routes, fail closed for unfinished work.
CREATE FUNCTION edupilot_test.guard_finalization_publication() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.publication_status = 'PUBLISHED' AND EXISTS (
        SELECT 1 FROM edupilot_test.test_robot_finalization_work w
        WHERE w.version_id=NEW.id AND (w.compiled_revision IS NULL OR w.compiled_revision<>w.revision)
    ) THEN RAISE EXCEPTION 'SCENARIO_FINALIZATION_REQUIRED'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER finalization_publication_guard BEFORE UPDATE ON edupilot_test.test_robot_scenario_version
FOR EACH ROW EXECUTE FUNCTION edupilot_test.guard_finalization_publication();
