package com.scholarmba.ai.robot.catalog.admin.dto;

import java.util.UUID;

public record CatalogMutationResponse(UUID projectId, long configurationVersion, String state,
                                      boolean robotConfigured) { }
