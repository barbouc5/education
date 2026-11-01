-- Administrative optimistic locking is independent of the signed Robot catalog version.
-- Existing configuration versions and all Robot proofs/audits remain unchanged.
ALTER TABLE edupilot_test.test_project
    ADD COLUMN project_revision BIGINT NOT NULL DEFAULT 1,
    ADD CONSTRAINT test_project_revision_positive CHECK (project_revision > 0);
