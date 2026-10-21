package com.scholarmba.ai.robot.catalog.admin.repository;

import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeyword;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeywordArgument;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotProfile;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class RobotCatalogAdminRepository {
    private final JdbcTemplate jdbcTemplate;

    public RobotCatalogAdminRepository(JdbcTemplate jdbcTemplate) { this.jdbcTemplate = jdbcTemplate; }

    public Optional<AdminRobotProfile> findProfile(UUID projectId) {
        return jdbcTemplate.query("""
                SELECT project_id, catalog_version, test_setup_keyword, test_teardown_keyword,
                       catalog_configured, resources_configured, validated_configuration_version,
                       validated_at, activated_at
                  FROM edupilot_test.test_project_robot_profile WHERE project_id = ?
                """, (rs, row) -> new AdminRobotProfile(
                rs.getObject("project_id", UUID.class), rs.getString("catalog_version"),
                rs.getString("test_setup_keyword"), rs.getString("test_teardown_keyword"),
                rs.getBoolean("catalog_configured"), rs.getBoolean("resources_configured"),
                rs.getObject("validated_configuration_version", Long.class),
                rs.getTimestamp("validated_at") == null ? null : rs.getTimestamp("validated_at").toInstant(),
                rs.getTimestamp("activated_at") == null ? null : rs.getTimestamp("activated_at").toInstant()
        ), projectId).stream().findFirst();
    }

    public List<AdminRobotResource> findAssociatedResources(UUID projectId) {
        return jdbcTemplate.query("""
                SELECT r.id, r.technical_key, r.display_name, r.relative_path, r.sha256, r.physical_verified_at,
                       r.active AS registry_active, TRUE AS associated,
                       prr.active AS association_active, prr.import_order
                  FROM edupilot_test.test_project_robot_resource prr
                  JOIN edupilot_test.robot_resource r ON r.id = prr.resource_id
                 WHERE prr.project_id = ?
                 ORDER BY prr.import_order, r.technical_key, r.id
                """, (rs, row) -> new AdminRobotResource(
                rs.getObject("id", UUID.class), rs.getString("technical_key"),
                rs.getString("display_name"), rs.getString("relative_path"), rs.getString("sha256"),
                rs.getTimestamp("physical_verified_at") == null ? null : rs.getTimestamp("physical_verified_at").toInstant(),
                rs.getBoolean("registry_active"), true, rs.getBoolean("association_active"),
                rs.getInt("import_order")
        ), projectId);
    }

    public List<AdminRobotKeyword> findKeywords(UUID projectId) {
        List<KeywordRow> rows = jdbcTemplate.query("""
                SELECT id, project_id, resource_id, name, normalized_name, business_description,
                       active, display_order
                  FROM edupilot_test.test_robot_keyword WHERE project_id = ?
                 ORDER BY display_order, name, id
                """, (rs, row) -> new KeywordRow(
                rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class),
                rs.getObject("resource_id", UUID.class), rs.getString("name"),
                rs.getString("normalized_name"), rs.getString("business_description"),
                rs.getBoolean("active"), rs.getInt("display_order")
        ), projectId);
        if (rows.isEmpty()) return List.of();

        Map<UUID, List<String>> values = allowedValues(projectId);
        Map<UUID, List<AdminRobotKeywordArgument>> arguments = arguments(projectId, values);
        return rows.stream().map(row -> new AdminRobotKeyword(
                row.id(), row.projectId(), row.resourceId(), row.name(), row.normalizedName(),
                row.businessDescription(), row.active(), row.displayOrder(),
                arguments.getOrDefault(row.id(), List.of())
        )).toList();
    }

    public Optional<AdminRobotKeyword> findKeyword(UUID projectId, UUID keywordId) {
        return findKeywords(projectId).stream().filter(keyword -> keyword.id().equals(keywordId)).findFirst();
    }

    private Map<UUID, List<AdminRobotKeywordArgument>> arguments(
            UUID projectId, Map<UUID, List<String>> values) {
        Map<UUID, List<AdminRobotKeywordArgument>> result = new LinkedHashMap<>();
        jdbcTemplate.query("""
                SELECT a.id, a.keyword_id, a.position, a.name, a.type, a.max_length, a.required
                  FROM edupilot_test.test_robot_keyword_argument a
                  JOIN edupilot_test.test_robot_keyword k ON k.id = a.keyword_id
                 WHERE k.project_id = ? ORDER BY k.display_order, a.position, a.name, a.id
                """, (RowCallbackHandler) rs -> {
            UUID id = rs.getObject("id", UUID.class);
            result.computeIfAbsent(rs.getObject("keyword_id", UUID.class), ignored -> new ArrayList<>())
                    .add(new AdminRobotKeywordArgument(id, rs.getInt("position"), rs.getString("name"),
                            rs.getString("type"), rs.getInt("max_length"), rs.getBoolean("required"),
                            values.getOrDefault(id, List.of())));
        }, projectId);
        result.replaceAll((ignored, list) -> List.copyOf(list));
        return Map.copyOf(result);
    }

    private Map<UUID, List<String>> allowedValues(UUID projectId) {
        Map<UUID, List<String>> result = new LinkedHashMap<>();
        jdbcTemplate.query("""
                SELECT v.argument_id, v.value
                  FROM edupilot_test.test_robot_argument_allowed_value v
                  JOIN edupilot_test.test_robot_keyword_argument a ON a.id = v.argument_id
                  JOIN edupilot_test.test_robot_keyword k ON k.id = a.keyword_id
                 WHERE k.project_id = ?
                 ORDER BY k.display_order, a.position, v.display_order, v.value
                """, (RowCallbackHandler) rs -> result.computeIfAbsent(rs.getObject("argument_id", UUID.class), ignored -> new ArrayList<>())
                        .add(rs.getString("value")), projectId);
        result.replaceAll((ignored, list) -> List.copyOf(list));
        return Map.copyOf(result);
    }

    private record KeywordRow(UUID id, UUID projectId, UUID resourceId, String name, String normalizedName,
                              String businessDescription, boolean active, int displayOrder) { }
}
