package com.scholarmba.ai.robot.catalog.admin.dto;

import java.util.List;
import java.util.UUID;

public record ProjectRobotCatalogAdminResponse(
        UUID projectId, long configurationVersion, String state, String executionState,
        boolean robotConfigured, RobotProfileAdminResponse profile,
        List<RobotResourceAdminResponse> resources, List<RobotKeywordAdminResponse> keywords
) {
    public ProjectRobotCatalogAdminResponse(UUID projectId, long configurationVersion, String state,
                                            RobotProfileAdminResponse profile,
                                            List<RobotResourceAdminResponse> resources,
                                            List<RobotKeywordAdminResponse> keywords) {
        this(projectId, configurationVersion, state, "NON_EXECUTABLE", false, profile, resources, keywords);
    }
}
