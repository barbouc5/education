package com.scholarmba.ai.robot.catalog.certification;

import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeyword;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;

import java.util.Map;

/** Single canonical V4 manifest shape shared by certification, proof promotion and eligibility. */
public final class RobotCatalogManifestFactory {
    private RobotCatalogManifestFactory() { }

    public static Map<String, Object> from(ProjectRobotCatalogAdminView view) {
        return Map.of(
                "resources", view.resources().stream()
                        .filter(resource -> resource.registryActive() && Boolean.TRUE.equals(resource.associationActive()))
                        .map(resource -> Map.of("relativePath", resource.relativePath())).toList(),
                "keywords", view.keywords().stream().filter(AdminRobotKeyword::active)
                        .map(keyword -> Map.of("name", keyword.name(), "arguments", keyword.arguments().stream()
                                .map(argument -> Map.of("name", argument.name())).toList())).toList());
    }

    public static Map<String, Object> from(ProjectRobotCatalogSnapshot snapshot) {
        return Map.of(
                "resources", snapshot.resources().stream()
                        .map(resource -> Map.of("relativePath", resource.relativePath())).toList(),
                "keywords", snapshot.keywords().stream()
                        .map(keyword -> Map.of("name", keyword.name(), "arguments", keyword.arguments().stream()
                                .map(argument -> Map.of("name", argument.name())).toList())).toList());
    }
}
