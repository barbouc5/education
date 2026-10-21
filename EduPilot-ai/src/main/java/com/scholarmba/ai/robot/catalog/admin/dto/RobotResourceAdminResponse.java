package com.scholarmba.ai.robot.catalog.admin.dto;

import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotResource;

import java.time.Instant;
import java.util.UUID;

public record RobotResourceAdminResponse(
        UUID id, String technicalKey, String displayName, String relativePath, String sha256,
        Instant physicalVerifiedAt,
        boolean registryActive, boolean associated, Boolean associationActive, Integer importOrder
) {
    public RobotResourceAdminResponse(UUID id, String technicalKey, String displayName, String relativePath,
                                      String sha256, boolean registryActive, boolean associated,
                                      Boolean associationActive, Integer importOrder) {
        this(id, technicalKey, displayName, relativePath, sha256, null, registryActive, associated,
                associationActive, importOrder);
    }

    public static RobotResourceAdminResponse from(AdminRobotResource resource) {
        return new RobotResourceAdminResponse(resource.id(), resource.technicalKey(), resource.displayName(),
                resource.relativePath(), resource.sha256(), resource.physicalVerifiedAt(),
                resource.registryActive(), resource.associated(),
                resource.associationActive(), resource.importOrder());
    }
}
