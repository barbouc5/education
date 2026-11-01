-- Availability for new projects is independent of existing project engine identity.
CREATE TABLE edupilot_test.test_engine (
    code VARCHAR(40) PRIMARY KEY,
    label VARCHAR(120) NOT NULL CHECK (btrim(label) <> ''),
    active BOOLEAN NOT NULL DEFAULT FALSE
);

INSERT INTO edupilot_test.test_engine (code, label, active)
VALUES ('ROBOT_FRAMEWORK', 'Robot Framework', TRUE);

ALTER TABLE edupilot_test.test_project
    ADD CONSTRAINT fk_test_project_test_engine
    FOREIGN KEY (test_engine) REFERENCES edupilot_test.test_engine(code);
-- V18's supported-engine constraint and immutability trigger remain unchanged.
