package com.scholarmba.ai.project.dto;

import com.scholarmba.ai.project.model.TestEnvironment;

import java.util.UUID;

public record EnvironmentResponse(
        UUID id,
        UUID projectId,
        String code,
        String name,
        String browserBaseUrl,
        String runnerBaseUrl,
        boolean active
) {
    public static EnvironmentResponse from(TestEnvironment environment) {
        return new EnvironmentResponse(environment.id(), environment.projectId(), environment.code(),
                environment.name(), environment.browserBaseUrl(), environment.runnerBaseUrl(), environment.active());
    }
}
