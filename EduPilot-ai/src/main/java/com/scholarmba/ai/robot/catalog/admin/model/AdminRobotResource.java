package com.scholarmba.ai.robot.catalog.admin.model;

import java.time.Instant;
import java.util.UUID;

public record AdminRobotResource(
        UUID id, String technicalKey, String displayName, String relativePath, String sha256,
        Instant physicalVerifiedAt,
        boolean registryActive, boolean associated, Boolean associationActive, Integer importOrder
) {
    public AdminRobotResource(UUID id, String technicalKey, String displayName, String relativePath, String sha256,
                              boolean registryActive, boolean associated, Boolean associationActive,
                              Integer importOrder) {
        this(id, technicalKey, displayName, relativePath, sha256, null, registryActive, associated,
                associationActive, importOrder);
    }
}
