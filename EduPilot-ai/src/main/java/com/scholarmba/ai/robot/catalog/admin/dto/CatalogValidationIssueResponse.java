package com.scholarmba.ai.robot.catalog.admin.dto;

public record CatalogValidationIssueResponse(String severity, String code, String path, String message) { }
