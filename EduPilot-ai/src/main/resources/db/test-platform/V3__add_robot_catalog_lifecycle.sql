ALTER TABLE edupilot_test.test_project_robot_profile
    ADD COLUMN validated_configuration_version BIGINT,
    ADD COLUMN validated_at TIMESTAMPTZ,
    ADD COLUMN activated_at TIMESTAMPTZ,
    ADD CONSTRAINT test_project_robot_profile_validation_pair
        CHECK ((validated_configuration_version IS NULL) = (validated_at IS NULL)),
    ADD CONSTRAINT test_project_robot_profile_activation_requires_validation
        CHECK (activated_at IS NULL OR validated_configuration_version IS NOT NULL);

ALTER TABLE edupilot_test.robot_resource
    ADD COLUMN physical_verified_at TIMESTAMPTZ,
    ADD CONSTRAINT robot_resource_physical_verification_requires_sha256
        CHECK (physical_verified_at IS NULL OR sha256 IS NOT NULL);

COMMENT ON COLUMN edupilot_test.robot_resource.physical_verified_at IS
    'Renseigne uniquement par un processus controle apres presence, SHA-256 et imports transitifs verifies';

-- Le catalogue historique reste actif. Cette initialisation atteste uniquement la
-- validation logique de sa configuration V2, jamais la présence ou l'empreinte du fichier.
UPDATE edupilot_test.test_project_robot_profile profile
   SET validated_configuration_version = project.configuration_version,
       validated_at = CURRENT_TIMESTAMP,
       activated_at = CURRENT_TIMESTAMP
  FROM edupilot_test.test_project project
 WHERE project.id = profile.project_id
   AND project.technical_key = 'edupilot'
   AND profile.catalog_configured = TRUE
   AND profile.resources_configured = TRUE
   AND profile.validated_configuration_version IS NULL;
