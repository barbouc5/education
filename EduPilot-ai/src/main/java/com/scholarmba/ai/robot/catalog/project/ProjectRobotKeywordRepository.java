package com.scholarmba.ai.robot.catalog.project;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class ProjectRobotKeywordRepository {
    private final JdbcTemplate jdbcTemplate;

    public ProjectRobotKeywordRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<ProjectRobotKeyword> findActiveByProjectId(UUID projectId) {
        List<KeywordRow> keywords = findKeywords(projectId);
        if (keywords.isEmpty()) return List.of();

        Map<UUID, List<String>> allowedValues = findAllowedValues(projectId);
        Map<UUID, List<ProjectRobotKeywordArgument>> arguments = findArguments(projectId, allowedValues);
        return keywords.stream()
                .map(keyword -> new ProjectRobotKeyword(
                        keyword.id(), keyword.resourceId(), keyword.name(), keyword.normalizedName(),
                        keyword.businessDescription(), keyword.displayOrder(),
                        arguments.getOrDefault(keyword.id(), List.of())
                ))
                .toList();
    }

    private List<KeywordRow> findKeywords(UUID projectId) {
        return jdbcTemplate.query("""
                SELECT k.id, k.resource_id, k.name, k.normalized_name,
                       k.business_description, k.display_order
                  FROM edupilot_test.test_robot_keyword k
                  JOIN edupilot_test.test_project_robot_resource prr
                    ON prr.project_id = k.project_id AND prr.resource_id = k.resource_id
                  JOIN edupilot_test.robot_resource r ON r.id = k.resource_id
                 WHERE k.project_id = ?
                   AND k.active = TRUE
                   AND prr.active = TRUE
                   AND r.active = TRUE
                 ORDER BY k.display_order, k.name
                """, (rs, row) -> new KeywordRow(
                rs.getObject("id", UUID.class),
                rs.getObject("resource_id", UUID.class),
                rs.getString("name"),
                rs.getString("normalized_name"),
                rs.getString("business_description"),
                rs.getInt("display_order")
        ), projectId);
    }

    private Map<UUID, List<ProjectRobotKeywordArgument>> findArguments(
            UUID projectId,
            Map<UUID, List<String>> allowedValues
    ) {
        Map<UUID, List<ProjectRobotKeywordArgument>> byKeyword = new LinkedHashMap<>();
        jdbcTemplate.query("""
                SELECT a.id, a.keyword_id, a.position, a.name, a.type, a.max_length, a.required
                  FROM edupilot_test.test_robot_keyword_argument a
                  JOIN edupilot_test.test_robot_keyword k ON k.id = a.keyword_id
                  JOIN edupilot_test.test_project_robot_resource prr
                    ON prr.project_id = k.project_id AND prr.resource_id = k.resource_id
                  JOIN edupilot_test.robot_resource r ON r.id = k.resource_id
                 WHERE k.project_id = ?
                   AND k.active = TRUE
                   AND prr.active = TRUE
                   AND r.active = TRUE
                 ORDER BY k.display_order, a.position, a.name
                """, rs -> {
            UUID argumentId = rs.getObject("id", UUID.class);
            UUID keywordId = rs.getObject("keyword_id", UUID.class);
            byKeyword.computeIfAbsent(keywordId, ignored -> new ArrayList<>()).add(
                    new ProjectRobotKeywordArgument(
                            argumentId,
                            rs.getInt("position"),
                            rs.getString("name"),
                            rs.getString("type"),
                            rs.getInt("max_length"),
                            rs.getBoolean("required"),
                            allowedValues.getOrDefault(argumentId, List.of())
                    )
            );
        }, projectId);
        byKeyword.replaceAll((ignored, values) -> List.copyOf(values));
        return Map.copyOf(byKeyword);
    }

    private Map<UUID, List<String>> findAllowedValues(UUID projectId) {
        Map<UUID, List<String>> byArgument = new LinkedHashMap<>();
        jdbcTemplate.query("""
                SELECT v.argument_id, v.value
                  FROM edupilot_test.test_robot_argument_allowed_value v
                  JOIN edupilot_test.test_robot_keyword_argument a ON a.id = v.argument_id
                  JOIN edupilot_test.test_robot_keyword k ON k.id = a.keyword_id
                  JOIN edupilot_test.test_project_robot_resource prr
                    ON prr.project_id = k.project_id AND prr.resource_id = k.resource_id
                  JOIN edupilot_test.robot_resource r ON r.id = k.resource_id
                 WHERE k.project_id = ?
                   AND k.active = TRUE
                   AND prr.active = TRUE
                   AND r.active = TRUE
                 ORDER BY k.display_order, a.position, v.display_order, v.value
                """, (RowCallbackHandler) rs -> byArgument
                .computeIfAbsent(rs.getObject("argument_id", UUID.class), ignored -> new ArrayList<>())
                .add(rs.getString("value")), projectId);
        byArgument.replaceAll((ignored, values) -> List.copyOf(values));
        return Map.copyOf(byArgument);
    }

    private record KeywordRow(
            UUID id,
            UUID resourceId,
            String name,
            String normalizedName,
            String businessDescription,
            int displayOrder
    ) {
    }
}
