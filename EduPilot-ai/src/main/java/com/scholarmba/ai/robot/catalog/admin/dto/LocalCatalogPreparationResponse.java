package com.scholarmba.ai.robot.catalog.admin.dto;

import java.util.List;
import java.util.UUID;

public record LocalCatalogPreparationResponse(
        UUID projectId,
        long configurationVersion,
        String status,
        boolean alreadyReady,
        List<Step> steps,
        String blockedCode,
        String blockedMessage,
        CatalogValidationResponse validation,
        ProjectRobotCatalogAdminResponse catalog
) {
    public LocalCatalogPreparationResponse {
        steps = List.copyOf(steps);
    }

    public record Step(String name, String status, String message) { }
}
