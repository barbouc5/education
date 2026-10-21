package com.scholarmba.ai.robot.catalog.project;

import com.scholarmba.ai.robot.catalog.RobotKeywordCatalog;

import java.util.List;
import java.util.UUID;

public record ProjectRobotCatalogSnapshot(
        UUID projectId,
        long configurationVersion,
        ProjectRobotProfile profile,
        List<ProjectRobotResource> resources,
        List<ProjectRobotKeyword> keywords
) {
    public ProjectRobotCatalogSnapshot {
        resources = resources == null ? List.of() : List.copyOf(resources);
        keywords = keywords == null ? List.of() : List.copyOf(keywords);
    }

    public RobotKeywordCatalog toLegacyCatalog() {
        return new RobotKeywordCatalog(profile.catalogVersion(), keywords.stream()
                .map(ProjectRobotKeyword::toLegacyDefinition)
                .toList());
    }
}
