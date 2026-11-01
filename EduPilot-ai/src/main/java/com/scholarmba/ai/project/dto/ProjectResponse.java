package com.scholarmba.ai.project.dto;

import com.scholarmba.ai.project.model.TestProject;

import java.util.UUID;

public record ProjectResponse(
        UUID id,
        String technicalKey,
        String name,
        String description,
        String applicationType,
        boolean active,
        boolean robotConfigured,
        long configurationVersion,
        long projectRevision,
        com.scholarmba.ai.project.model.TestEngine testEngine
) {
    public static ProjectResponse from(TestProject project) {
        return new ProjectResponse(project.id(), project.technicalKey(), project.name(), project.description(),
                project.applicationType(), project.active(), project.robotConfigured(),
                project.configurationVersion(), project.projectRevision(), project.testEngine());
    }
}
