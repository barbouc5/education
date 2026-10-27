package com.scholarmba.ai.robot.catalog.admin.repository;

import com.scholarmba.ai.robot.catalog.admin.dto.RobotKeywordArgumentRequest;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotKeywordRequest;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotProfileRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class RobotCatalogAdminWriteRepository {
    private final JdbcTemplate jdbcTemplate;

    public RobotCatalogAdminWriteRepository(JdbcTemplate jdbcTemplate) { this.jdbcTemplate = jdbcTemplate; }

    public boolean advanceVersion(UUID projectId, long expectedVersion) {
        return jdbcTemplate.update("""
                UPDATE edupilot_test.test_project
                   SET configuration_version = configuration_version + 1, updated_at = CURRENT_TIMESTAMP
                 WHERE id = ? AND configuration_version = ?
                """, projectId, expectedVersion) == 1;
    }

    public Optional<Long> lockProjectVersion(UUID projectId) {
        return jdbcTemplate.query("""
                SELECT configuration_version FROM edupilot_test.test_project
                 WHERE id = ? FOR UPDATE
                """, (rs, row) -> rs.getLong(1), projectId).stream().findFirst();
    }

    public void invalidate(UUID projectId, boolean resourcesChanged) {
        jdbcTemplate.update("""
                UPDATE edupilot_test.test_project_robot_profile
                   SET design_enabled = FALSE, validated_configuration_version = NULL, validated_at = NULL, activated_at = NULL,
                       catalog_configured = FALSE,
                       resources_configured = CASE WHEN ? THEN FALSE ELSE resources_configured END,
                       updated_at = CURRENT_TIMESTAMP
                 WHERE project_id = ?
                """, resourcesChanged, projectId);
    }

    public boolean approvedResourceExists(UUID resourceId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM edupilot_test.robot_resource WHERE id = ? AND active = TRUE",
                Integer.class, resourceId);
        return count != null && count == 1;
    }

    public boolean associatedResourceExists(UUID projectId, UUID resourceId) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM edupilot_test.test_project_robot_resource
                 WHERE project_id = ? AND resource_id = ?
                """, Integer.class, projectId, resourceId);
        return count != null && count == 1;
    }

    public boolean activeAssociatedResourceExists(UUID projectId, UUID resourceId) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT count(*)
                  FROM edupilot_test.test_project_robot_resource prr
                  JOIN edupilot_test.robot_resource r ON r.id = prr.resource_id
                 WHERE prr.project_id = ? AND prr.resource_id = ? AND prr.active = TRUE AND r.active = TRUE
                """, Integer.class, projectId, resourceId);
        return count != null && count == 1;
    }

    /** Locks every other currently executable project that would be affected by a shared file replacement. */
    public List<UUID> lockOtherActiveProjectsUsingResource(UUID projectId, UUID resourceId) {
        return jdbcTemplate.query("""
                SELECT p.id
                  FROM edupilot_test.test_project_robot_resource prr
                  JOIN edupilot_test.test_project p ON p.id = prr.project_id
                  JOIN edupilot_test.test_project_robot_profile profile ON profile.project_id = p.id
                 WHERE prr.resource_id = ?
                   AND prr.project_id <> ?
                   AND prr.active = TRUE
                   AND profile.catalog_configured = TRUE
                   AND profile.resources_configured = TRUE
                   AND profile.activated_at IS NOT NULL
                   AND profile.validated_configuration_version = p.configuration_version
                 FOR UPDATE OF p
                """, (rs, row) -> rs.getObject(1, UUID.class), resourceId, projectId);
    }

    /** A resource file change makes the global V3 physical proof unusable until a new V4 attestation is promoted. */
    public boolean clearPhysicalProof(UUID resourceId) {
        return jdbcTemplate.update("""
                UPDATE edupilot_test.robot_resource
                   SET sha256 = NULL, physical_verified_at = NULL, updated_at = CURRENT_TIMESTAMP
                 WHERE id = ? AND active = TRUE
                """, resourceId) == 1;
    }

    public void associateResource(UUID projectId, UUID resourceId, int importOrder) {
        jdbcTemplate.update("""
                INSERT INTO edupilot_test.test_project_robot_resource
                    (project_id, resource_id, import_order, active)
                VALUES (?, ?, ?, TRUE)
                ON CONFLICT (project_id, resource_id) DO UPDATE
                   SET import_order = EXCLUDED.import_order, active = TRUE, updated_at = CURRENT_TIMESTAMP
                """, projectId, resourceId, importOrder);
    }

    public void setResourceStatus(UUID projectId, UUID resourceId, boolean active) {
        jdbcTemplate.update("""
                UPDATE edupilot_test.test_project_robot_resource
                   SET active = ?, updated_at = CURRENT_TIMESTAMP
                 WHERE project_id = ? AND resource_id = ?
                """, active, projectId, resourceId);
    }

    public List<String> activeKeywordDependencies(UUID projectId, UUID resourceId) {
        return jdbcTemplate.queryForList("""
                SELECT name FROM edupilot_test.test_robot_keyword
                 WHERE project_id = ? AND resource_id = ? AND active = TRUE ORDER BY display_order, name
                """, String.class, projectId, resourceId);
    }

    public boolean keywordExists(UUID projectId, UUID keywordId) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM edupilot_test.test_robot_keyword WHERE project_id = ? AND id = ?
                """, Integer.class, projectId, keywordId);
        return count != null && count == 1;
    }

    public UUID insertKeyword(UUID projectId, RobotKeywordRequest request, String normalizedName) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO edupilot_test.test_robot_keyword
                    (id, project_id, resource_id, name, normalized_name, business_description, active, display_order)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, id, projectId, request.resourceId(), request.name(), normalizedName,
                normalizeDescription(request.businessDescription()), request.active(), request.displayOrder());
        replaceArguments(id, request.arguments());
        return id;
    }

    public void updateKeyword(UUID projectId, UUID keywordId, RobotKeywordRequest request, String normalizedName) {
        int changed = jdbcTemplate.update("""
                UPDATE edupilot_test.test_robot_keyword
                   SET resource_id = ?, name = ?, normalized_name = ?, business_description = ?, active = ?,
                       display_order = ?, updated_at = CURRENT_TIMESTAMP
                 WHERE project_id = ? AND id = ?
                """, request.resourceId(), request.name(), normalizedName,
                normalizeDescription(request.businessDescription()), request.active(), request.displayOrder(),
                projectId, keywordId);
        if (changed != 1) throw new IllegalStateException("Mot-cle Robot introuvable pendant la transaction");
        jdbcTemplate.update("DELETE FROM edupilot_test.test_robot_keyword_argument WHERE keyword_id = ?", keywordId);
        replaceArguments(keywordId, request.arguments());
    }

    public void setKeywordStatus(UUID projectId, UUID keywordId, boolean active) {
        jdbcTemplate.update("""
                UPDATE edupilot_test.test_robot_keyword SET active = ?, updated_at = CURRENT_TIMESTAMP
                 WHERE project_id = ? AND id = ?
                """, active, projectId, keywordId);
    }

    public void upsertProfile(UUID projectId, RobotProfileRequest request) {
        jdbcTemplate.update("""
                INSERT INTO edupilot_test.test_project_robot_profile
                    (project_id, catalog_version, test_setup_keyword, test_teardown_keyword,
                     catalog_configured, resources_configured)
                VALUES (?, ?, ?, ?, FALSE, FALSE)
                ON CONFLICT (project_id) DO UPDATE
                   SET catalog_version = EXCLUDED.catalog_version,
                       test_setup_keyword = EXCLUDED.test_setup_keyword,
                       test_teardown_keyword = EXCLUDED.test_teardown_keyword,
                       updated_at = CURRENT_TIMESTAMP
                """, projectId, request.catalogVersion(), request.testSetupKeyword(), request.testTeardownKeyword());
    }

    public void markValidated(UUID projectId, long version) {
        jdbcTemplate.update("""
                UPDATE edupilot_test.test_project_robot_profile
                   SET design_enabled = TRUE, validated_configuration_version = ?, validated_at = CURRENT_TIMESTAMP,
                       updated_at = CURRENT_TIMESTAMP
                 WHERE project_id = ?
                """, version, projectId);
    }

    public void activate(UUID projectId) {
        jdbcTemplate.update("""
                UPDATE edupilot_test.test_project_robot_profile
                   SET catalog_configured = TRUE, resources_configured = TRUE,
                       activated_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP
                 WHERE project_id = ?
                """, projectId);
    }

    public void deactivate(UUID projectId) {
        jdbcTemplate.update("""
                UPDATE edupilot_test.test_project_robot_profile
                   SET design_enabled = FALSE, catalog_configured = FALSE, activated_at = NULL, updated_at = CURRENT_TIMESTAMP
                 WHERE project_id = ?
                """, projectId);
    }

    /** Called only after a persisted, cryptographically verified V4 attestation is revalidated. */
    public boolean recordPhysicalProof(UUID resourceId, String sha256) {
        return jdbcTemplate.update("""
                UPDATE edupilot_test.robot_resource
                   SET sha256 = ?, physical_verified_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP
                 WHERE id = ? AND active = TRUE
                """, sha256, resourceId) == 1;
    }

    private void replaceArguments(UUID keywordId, List<RobotKeywordArgumentRequest> arguments) {
        for (RobotKeywordArgumentRequest argument : arguments) {
            UUID argumentId = UUID.randomUUID();
            jdbcTemplate.update("""
                    INSERT INTO edupilot_test.test_robot_keyword_argument
                        (id, keyword_id, position, name, type, max_length, required)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, argumentId, keywordId, argument.position(), argument.name(), argument.type(),
                    argument.maxLength(), argument.required());
            for (int order = 0; order < argument.allowedValues().size(); order++) {
                jdbcTemplate.update("""
                        INSERT INTO edupilot_test.test_robot_argument_allowed_value
                            (argument_id, value, display_order) VALUES (?, ?, ?)
                        """, argumentId, argument.allowedValues().get(order), order);
            }
        }
    }

    private String normalizeDescription(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
