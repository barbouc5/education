package com.scholarmba.ai.project.model;

import java.time.Instant;
import java.util.UUID;

public record TestProject(
        UUID id,
        String technicalKey,
        String name,
        String description,
        String applicationType,
        boolean active,
        boolean robotConfigured,
        long configurationVersion,
        Instant createdAt,
        Instant updatedAt
) {
}
