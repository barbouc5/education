package com.scholarmba.ai.robot.catalog.project;

import java.util.UUID;

public record ProjectRobotResource(
        UUID id,
        String technicalKey,
        String displayName,
        String relativePath,
        String sha256,
        int importOrder
) {
}
