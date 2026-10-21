package com.scholarmba.ai.robot.catalog.admin.model;

import java.util.List;
import java.util.UUID;

public record ProjectRobotCatalogAdminView(
        UUID projectId, long configurationVersion, boolean robotConfigured, AdminRobotProfile profile,
        List<AdminRobotResource> resources, List<AdminRobotKeyword> keywords
) {
    public ProjectRobotCatalogAdminView {
        resources = resources == null ? List.of() : List.copyOf(resources);
        keywords = keywords == null ? List.of() : List.copyOf(keywords);
    }

    public ProjectRobotCatalogAdminView(UUID projectId, long configurationVersion, AdminRobotProfile profile,
                                        List<AdminRobotResource> resources, List<AdminRobotKeyword> keywords) {
        this(projectId, configurationVersion, false, profile, resources, keywords);
    }

    public ProjectRobotCatalogAdminView(UUID projectId, long configurationVersion,
                                        com.scholarmba.ai.robot.catalog.project.ProjectRobotProfile profile,
                                        List<AdminRobotResource> resources, List<AdminRobotKeyword> keywords) {
        this(projectId, configurationVersion, false, profile == null ? null : new AdminRobotProfile(
                profile.projectId(), profile.catalogVersion(), profile.testSetupKeyword(),
                profile.testTeardownKeyword(), profile.catalogConfigured(), profile.resourcesConfigured(),
                null, null, null), resources, keywords);
    }
}
