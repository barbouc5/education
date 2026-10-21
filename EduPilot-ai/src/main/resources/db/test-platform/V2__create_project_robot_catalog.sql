CREATE TABLE edupilot_test.robot_resource (
    id UUID PRIMARY KEY,
    technical_key VARCHAR(80) NOT NULL UNIQUE,
    display_name VARCHAR(120) NOT NULL,
    relative_path VARCHAR(255) NOT NULL UNIQUE,
    sha256 CHAR(64),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT robot_resource_technical_key_format
        CHECK (technical_key ~ '^[a-z][a-z0-9-]{1,79}$'),
    CONSTRAINT robot_resource_relative_path_safe
        CHECK (relative_path !~ '(^|/)[.][.](/|$)'
               AND position(chr(92) IN relative_path) = 0
               AND relative_path ~ '^[A-Za-z0-9][A-Za-z0-9._/-]*[.](robot|resource)$'),
    CONSTRAINT robot_resource_sha256_format
        CHECK (sha256 IS NULL OR sha256 ~ '^[0-9a-f]{64}$')
);

CREATE TABLE edupilot_test.test_project_robot_resource (
    project_id UUID NOT NULL REFERENCES edupilot_test.test_project(id) ON DELETE RESTRICT,
    resource_id UUID NOT NULL REFERENCES edupilot_test.robot_resource(id) ON DELETE RESTRICT,
    import_order INTEGER NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (project_id, resource_id),
    CONSTRAINT test_project_robot_resource_order_non_negative CHECK (import_order >= 0),
    CONSTRAINT test_project_robot_resource_order_unique UNIQUE (project_id, import_order)
);

CREATE TABLE edupilot_test.test_robot_keyword (
    id UUID PRIMARY KEY,
    project_id UUID NOT NULL REFERENCES edupilot_test.test_project(id) ON DELETE RESTRICT,
    resource_id UUID NOT NULL,
    name VARCHAR(120) NOT NULL,
    normalized_name VARCHAR(120) NOT NULL,
    business_description VARCHAR(1000),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    display_order INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT test_robot_keyword_project_resource_fk
        FOREIGN KEY (project_id, resource_id)
        REFERENCES edupilot_test.test_project_robot_resource(project_id, resource_id)
        ON DELETE RESTRICT,
    CONSTRAINT test_robot_keyword_name_not_blank CHECK (btrim(name) <> ''),
    CONSTRAINT test_robot_keyword_normalized_name_not_blank CHECK (btrim(normalized_name) <> ''),
    CONSTRAINT test_robot_keyword_name_safe
        CHECK (name = btrim(name)
               AND name !~ '[[:cntrl:]|]'
               AND name !~ '  '
               AND name !~ '[$@&%][{]'),
    CONSTRAINT test_robot_keyword_order_non_negative CHECK (display_order >= 0),
    CONSTRAINT test_robot_keyword_name_unique UNIQUE (project_id, normalized_name),
    CONSTRAINT test_robot_keyword_order_unique UNIQUE (project_id, display_order)
);

CREATE TABLE edupilot_test.test_robot_keyword_argument (
    id UUID PRIMARY KEY,
    keyword_id UUID NOT NULL REFERENCES edupilot_test.test_robot_keyword(id) ON DELETE CASCADE,
    position SMALLINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    type VARCHAR(30) NOT NULL,
    max_length INTEGER NOT NULL,
    required BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT test_robot_keyword_argument_position CHECK (position >= 0 AND position < 10),
    CONSTRAINT test_robot_keyword_argument_name_not_blank CHECK (btrim(name) <> ''),
    CONSTRAINT test_robot_keyword_argument_type CHECK (type IN ('TEXT', 'ROUTE')),
    CONSTRAINT test_robot_keyword_argument_length CHECK (max_length BETWEEN 1 AND 200),
    CONSTRAINT test_robot_keyword_argument_required CHECK (required),
    CONSTRAINT test_robot_keyword_argument_position_unique UNIQUE (keyword_id, position),
    CONSTRAINT test_robot_keyword_argument_name_unique UNIQUE (keyword_id, name)
);

CREATE TABLE edupilot_test.test_robot_argument_allowed_value (
    argument_id UUID NOT NULL REFERENCES edupilot_test.test_robot_keyword_argument(id) ON DELETE CASCADE,
    value VARCHAR(200) NOT NULL,
    display_order INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (argument_id, value),
    CONSTRAINT test_robot_argument_allowed_value_not_blank CHECK (btrim(value) <> ''),
    CONSTRAINT test_robot_argument_allowed_value_safe
        CHECK (value = btrim(value)
               AND value !~ '[[:cntrl:]|]'
               AND value !~ '  '
               AND value !~ '[$@&%][{]'),
    CONSTRAINT test_robot_argument_allowed_value_order_non_negative CHECK (display_order >= 0),
    CONSTRAINT test_robot_argument_allowed_value_order_unique UNIQUE (argument_id, display_order)
);

CREATE TABLE edupilot_test.test_project_robot_profile (
    project_id UUID PRIMARY KEY REFERENCES edupilot_test.test_project(id) ON DELETE RESTRICT,
    catalog_version VARCHAR(20) NOT NULL,
    test_setup_keyword VARCHAR(120),
    test_teardown_keyword VARCHAR(120),
    catalog_configured BOOLEAN NOT NULL DEFAULT FALSE,
    resources_configured BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT test_project_robot_profile_version_not_blank CHECK (btrim(catalog_version) <> ''),
    CONSTRAINT test_project_robot_profile_setup_safe
        CHECK (test_setup_keyword IS NULL OR
               (test_setup_keyword = btrim(test_setup_keyword)
                AND test_setup_keyword <> ''
                AND test_setup_keyword !~ '[[:cntrl:]|]'
                AND test_setup_keyword !~ '  '
                AND test_setup_keyword !~ '[$@&%][{]')),
    CONSTRAINT test_project_robot_profile_teardown_safe
        CHECK (test_teardown_keyword IS NULL OR
               (test_teardown_keyword = btrim(test_teardown_keyword)
                AND test_teardown_keyword <> ''
                AND test_teardown_keyword !~ '[[:cntrl:]|]'
                AND test_teardown_keyword !~ '  '
                AND test_teardown_keyword !~ '[$@&%][{]'))
);

CREATE INDEX test_robot_keyword_project_idx
    ON edupilot_test.test_robot_keyword(project_id);
CREATE INDEX test_robot_keyword_argument_keyword_idx
    ON edupilot_test.test_robot_keyword_argument(keyword_id);

INSERT INTO edupilot_test.robot_resource
    (id, technical_key, display_name, relative_path, active)
VALUES
    ('00000000-0000-0000-0000-000000002001', 'common', 'Ressource commune EduPilot', 'common.robot', TRUE);

INSERT INTO edupilot_test.test_project_robot_resource
    (project_id, resource_id, import_order, active)
VALUES
    ('00000000-0000-0000-0000-000000000001',
     '00000000-0000-0000-0000-000000002001', 0, TRUE);

INSERT INTO edupilot_test.test_robot_keyword
    (id, project_id, resource_id, name, normalized_name, business_description, active, display_order)
VALUES
    ('00000000-0000-0000-0000-000000003001',
     '00000000-0000-0000-0000-000000000001',
     '00000000-0000-0000-0000-000000002001',
     'Aller a la page EduPilot', 'alleralapageedupilot', NULL, TRUE, 0),
    ('00000000-0000-0000-0000-000000003002',
     '00000000-0000-0000-0000-000000000001',
     '00000000-0000-0000-0000-000000002001',
     'Verifier le shell EduPilot', 'verifierleshelledupilot', NULL, TRUE, 1),
    ('00000000-0000-0000-0000-000000003003',
     '00000000-0000-0000-0000-000000000001',
     '00000000-0000-0000-0000-000000002001',
     'Verifier le titre de page', 'verifierletitredepage', NULL, TRUE, 2);

INSERT INTO edupilot_test.test_robot_keyword_argument
    (id, keyword_id, position, name, type, max_length, required)
VALUES
    ('00000000-0000-0000-0000-000000004001',
     '00000000-0000-0000-0000-000000003001', 0, 'path', 'ROUTE', 32, TRUE),
    ('00000000-0000-0000-0000-000000004002',
     '00000000-0000-0000-0000-000000003003', 0, 'title', 'TEXT', 120, TRUE);

INSERT INTO edupilot_test.test_robot_argument_allowed_value
    (argument_id, value, display_order)
VALUES
    ('00000000-0000-0000-0000-000000004001', '/dashboard', 0),
    ('00000000-0000-0000-0000-000000004001', '/eleves', 1),
    ('00000000-0000-0000-0000-000000004001', '/classes', 2),
    ('00000000-0000-0000-0000-000000004001', '/enseignants', 3),
    ('00000000-0000-0000-0000-000000004001', '/cours', 4),
    ('00000000-0000-0000-0000-000000004001', '/notes', 5),
    ('00000000-0000-0000-0000-000000004001', '/absences', 6),
    ('00000000-0000-0000-0000-000000004001', '/bulletins', 7),
    ('00000000-0000-0000-0000-000000004001', '/ia', 8),
    ('00000000-0000-0000-0000-000000004001', '/administration', 9);

INSERT INTO edupilot_test.test_project_robot_profile
    (project_id, catalog_version, test_setup_keyword, test_teardown_keyword,
     catalog_configured, resources_configured)
VALUES
    ('00000000-0000-0000-0000-000000000001', '1.0',
     'Ouvrir le navigateur', 'Fermer le navigateur avec diagnostic', TRUE, TRUE);
