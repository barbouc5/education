package com.scholarmba.ai.project.model;

import java.time.Instant;
import java.util.UUID;

public record TestEnvironment(
        UUID id,
        UUID projectId,
        String code,
        String name,
        String browserBaseUrl,
        String runnerBaseUrl,
        boolean active,
        Instant createdAt,
        Instant updatedAt
) {
}
