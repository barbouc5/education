package com.scholarmba.ai.robot.catalog.admin.dto;

import java.util.List;
import java.util.UUID;

public record CatalogValidationResponse(
        UUID projectId, long configurationVersion, boolean valid,
        List<CatalogValidationIssueResponse> errors,
        List<CatalogValidationIssueResponse> warnings,
        List<String> unverifiedChecks
) { }
