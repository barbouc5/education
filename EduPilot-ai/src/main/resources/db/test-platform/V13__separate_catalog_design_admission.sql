-- Separate explicit logical admission from technical activation/certification.
ALTER TABLE edupilot_test.test_project_robot_profile
    ADD COLUMN design_enabled BOOLEAN NOT NULL DEFAULT FALSE;

-- Conservative compatibility: only previously active, currently validated catalogues are enabled.
-- Other catalogues require an explicit POST /validate (no Runner required).
UPDATE edupilot_test.test_project_robot_profile profile
   SET design_enabled = TRUE
  FROM edupilot_test.test_project project
 WHERE project.id = profile.project_id
   AND profile.catalog_configured AND profile.resources_configured
   AND profile.activated_at IS NOT NULL AND profile.validated_at IS NOT NULL
   AND profile.validated_configuration_version = project.configuration_version;
