-- Persistent, project-scoped identity for generated Robot scenarios.  Existing
-- volume-backed suites and reports deliberately remain untouched by this migration.
CREATE TABLE edupilot_test.test_robot_scenario (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES edupilot_test.test_project(id) ON DELETE RESTRICT,
    business_name VARCHAR(160) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    owner_user_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT test_robot_scenario_name_not_blank CHECK (btrim(business_name) <> ''),
    CONSTRAINT test_robot_scenario_status CHECK (status IN ('ACTIVE', 'ARCHIVED')),
    CONSTRAINT test_robot_scenario_project_pair UNIQUE (id, project_id)
);

CREATE INDEX test_robot_scenario_project_idx
    ON edupilot_test.test_robot_scenario(project_id, status, updated_at DESC);

-- Every source is retained as an immutable version once it has been published.
CREATE TABLE edupilot_test.test_robot_scenario_version (
    id UUID PRIMARY KEY,
    scenario_id UUID NOT NULL,
    project_id UUID NOT NULL,
    version_number INTEGER NOT NULL,
    business_description TEXT NOT NULL,
    robot_plan JSONB NOT NULL,
    robot_source TEXT NOT NULL,
    robot_source_sha256 CHAR(64) NOT NULL,
    catalog_configuration_version BIGINT NOT NULL CHECK (catalog_configuration_version > 0),
    publication_status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
    published_suite_reference VARCHAR(256),
    published_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT test_robot_scenario_version_scenario_fk
        FOREIGN KEY (scenario_id, project_id)
        REFERENCES edupilot_test.test_robot_scenario(id, project_id) ON DELETE RESTRICT,
    CONSTRAINT test_robot_scenario_version_number CHECK (version_number > 0),
    CONSTRAINT test_robot_scenario_version_unique UNIQUE (scenario_id, version_number),
    CONSTRAINT test_robot_scenario_version_project_pair UNIQUE (id, project_id),
    CONSTRAINT test_robot_scenario_version_source_hash CHECK (robot_source_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT test_robot_scenario_version_description_not_blank CHECK (btrim(business_description) <> ''),
    CONSTRAINT test_robot_scenario_version_publication CHECK (
        (publication_status = 'DRAFT' AND published_suite_reference IS NULL AND published_at IS NULL)
        OR
        (publication_status = 'PUBLISHED' AND published_suite_reference IS NOT NULL AND published_at IS NOT NULL)
    ),
    CONSTRAINT test_robot_scenario_version_publication_status CHECK (publication_status IN ('DRAFT', 'PUBLISHED')),
    CONSTRAINT test_robot_scenario_version_suite_reference_safe CHECK (
        published_suite_reference IS NULL OR
        (published_suite_reference !~ '(^|/)[.][.](/|$)'
         AND position(chr(92) IN published_suite_reference) = 0
         AND published_suite_reference ~ '^[A-Za-z0-9][A-Za-z0-9._/-]{0,255}$')
    )
);

CREATE INDEX test_robot_scenario_version_scenario_idx
    ON edupilot_test.test_robot_scenario_version(scenario_id, version_number DESC);

-- Supports the composite FK below: an environment may only be used with its own project.
ALTER TABLE edupilot_test.test_environment
    ADD CONSTRAINT test_environment_id_project_unique UNIQUE (id, project_id);

CREATE OR REPLACE FUNCTION edupilot_test.prevent_published_robot_scenario_version_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.publication_status = 'PUBLISHED' THEN
        RAISE EXCEPTION 'Published Robot scenario versions are immutable'
            USING ERRCODE = '55000';
    END IF;
    IF NEW.publication_status = 'PUBLISHED'
       AND (NEW.published_suite_reference IS NULL OR NEW.published_at IS NULL) THEN
        RAISE EXCEPTION 'Published Robot scenario version requires publication metadata'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER test_robot_scenario_version_immutable_after_publication
BEFORE UPDATE ON edupilot_test.test_robot_scenario_version
FOR EACH ROW EXECUTE FUNCTION edupilot_test.prevent_published_robot_scenario_version_mutation();

CREATE TABLE edupilot_test.test_robot_execution (
    id UUID PRIMARY KEY,
    scenario_version_id UUID NOT NULL,
    project_id UUID NOT NULL,
    environment_id UUID NOT NULL,
    runner_execution_id UUID NOT NULL UNIQUE,
    status VARCHAR(20) NOT NULL,
    queued_at TIMESTAMPTZ NOT NULL,
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    exit_code INTEGER,
    error_message VARCHAR(2000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT test_robot_execution_version_project_fk
        FOREIGN KEY (scenario_version_id, project_id)
        REFERENCES edupilot_test.test_robot_scenario_version(id, project_id) ON DELETE RESTRICT,
    CONSTRAINT test_robot_execution_environment_project_fk
        FOREIGN KEY (environment_id, project_id)
        REFERENCES edupilot_test.test_environment(id, project_id) ON DELETE RESTRICT,
    CONSTRAINT test_robot_execution_status CHECK (status IN ('QUEUED', 'RUNNING', 'PASSED', 'FAILED', 'ERROR', 'TIMED_OUT')),
    CONSTRAINT test_robot_execution_time_order CHECK (
        (started_at IS NULL OR started_at >= queued_at)
        AND (finished_at IS NULL OR (started_at IS NOT NULL AND finished_at >= started_at))
    ),
    CONSTRAINT test_robot_execution_terminal_fields CHECK (
        (status IN ('QUEUED', 'RUNNING') AND finished_at IS NULL)
        OR (status IN ('PASSED', 'FAILED', 'ERROR', 'TIMED_OUT') AND finished_at IS NOT NULL)
    )
);

CREATE INDEX test_robot_execution_scenario_version_idx
    ON edupilot_test.test_robot_execution(scenario_version_id, queued_at DESC);
CREATE INDEX test_robot_execution_project_environment_idx
    ON edupilot_test.test_robot_execution(project_id, environment_id, queued_at DESC);

CREATE TABLE edupilot_test.test_robot_execution_report (
    id UUID PRIMARY KEY,
    execution_id UUID NOT NULL REFERENCES edupilot_test.test_robot_execution(id) ON DELETE RESTRICT,
    report_type VARCHAR(20) NOT NULL,
    file_reference VARCHAR(512) NOT NULL,
    sha256 CHAR(64) NOT NULL,
    byte_size BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT test_robot_execution_report_type CHECK (report_type IN ('REPORT_HTML', 'LOG_HTML', 'OUTPUT_XML', 'SCREENSHOT')),
    CONSTRAINT test_robot_execution_report_unique_type UNIQUE (execution_id, report_type),
    CONSTRAINT test_robot_execution_report_sha256 CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT test_robot_execution_report_size CHECK (byte_size >= 0),
    CONSTRAINT test_robot_execution_report_reference_safe CHECK (
        file_reference !~ '(^|/)[.][.](/|$)'
        AND position(chr(92) IN file_reference) = 0
        AND file_reference ~ '^[A-Za-z0-9][A-Za-z0-9._/-]{0,511}$'
    )
);

CREATE INDEX test_robot_execution_report_execution_idx
    ON edupilot_test.test_robot_execution_report(execution_id, created_at);
