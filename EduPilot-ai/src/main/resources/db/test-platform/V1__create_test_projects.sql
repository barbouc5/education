CREATE TABLE test_project (
    id UUID PRIMARY KEY,
    technical_key VARCHAR(50) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    description VARCHAR(1000),
    application_type VARCHAR(40) NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    robot_configured BOOLEAN NOT NULL DEFAULT FALSE,
    configuration_version BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT test_project_technical_key_format
        CHECK (technical_key ~ '^[a-z][a-z0-9-]{1,49}$')
);

CREATE TABLE test_environment (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES test_project(id) ON DELETE RESTRICT,
    code VARCHAR(20) NOT NULL,
    name VARCHAR(80) NOT NULL,
    browser_base_url VARCHAR(500) NOT NULL,
    runner_base_url VARCHAR(500) NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT test_environment_code_format CHECK (code ~ '^[A-Z][A-Z0-9_]{1,19}$'),
    CONSTRAINT test_environment_project_code_unique UNIQUE (project_id, code)
);

CREATE INDEX test_environment_project_idx ON test_environment(project_id);

INSERT INTO test_project (
    id, technical_key, name, description, application_type, active, robot_configured
) VALUES (
    '00000000-0000-0000-0000-000000000001',
    'edupilot',
    'EduPilot',
    'Application de démonstration historique EduPilot',
    'ANGULAR_SPRING',
    TRUE,
    TRUE
) ON CONFLICT (technical_key) DO NOTHING;

INSERT INTO test_environment (
    id, project_id, code, name, browser_base_url, runner_base_url, active
) VALUES (
    '00000000-0000-0000-0000-000000000101',
    '00000000-0000-0000-0000-000000000001',
    'LOCAL',
    'Local',
    'http://localhost:4200',
    'http://web',
    TRUE
) ON CONFLICT (project_id, code) DO NOTHING;
