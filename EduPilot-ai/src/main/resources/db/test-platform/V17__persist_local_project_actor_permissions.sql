-- Empty by design: no ownership inference or retroactive permission grants.
CREATE TABLE edupilot_test.test_project_actor_permission (
    project_id UUID NOT NULL REFERENCES edupilot_test.test_project(id) ON DELETE RESTRICT,
    actor_id UUID NOT NULL,
    actor_origin VARCHAR(20) NOT NULL CHECK (actor_origin IN ('SIMULATED', 'AUTHENTICATED')),
    permission VARCHAR(40) NOT NULL CHECK (permission IN ('PROJECT_ACCESS', 'CREATE_DRAFT',
        'VALIDATE_SCENARIO', 'PREPARE_ROBOT_SOURCE', 'PUBLISH_SCENARIO', 'EXECUTE_SCENARIO')),
    grant_source VARCHAR(30) NOT NULL CHECK (grant_source IN ('PROJECT_CREATION', 'ADMINISTRATIVE_ATTACHMENT')),
    granted_by UUID NOT NULL,
    granted_by_origin VARCHAR(20) NOT NULL CHECK (granted_by_origin IN ('SIMULATED', 'AUTHENTICATED')),
    operator_reference VARCHAR(200) NOT NULL CHECK (btrim(operator_reference) <> ''),
    justification VARCHAR(1000) NOT NULL CHECK (btrim(justification) <> ''),
    granted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (project_id, actor_id, actor_origin, permission)
);
CREATE INDEX test_project_actor_permission_actor_idx
    ON edupilot_test.test_project_actor_permission(actor_id, actor_origin, project_id);
