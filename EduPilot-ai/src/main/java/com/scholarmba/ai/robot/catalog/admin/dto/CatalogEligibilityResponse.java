package com.scholarmba.ai.robot.catalog.admin.dto;

import java.util.UUID;

public record CatalogEligibilityResponse(UUID projectId, Long configurationVersion, boolean eligible,
                                         String status, String message) {
}
