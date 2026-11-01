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
        long projectRevision,
        Instant createdAt,
        Instant updatedAt,
        TestEngine testEngine
) {
    /** Compatibility for existing internal Robot fixtures/callers; persistence always reads the column. */
    public TestProject(UUID id, String technicalKey, String name, String description, String applicationType,
                       boolean active, boolean robotConfigured, long configurationVersion, long projectRevision,
                       Instant createdAt, Instant updatedAt) {
        this(id, technicalKey, name, description, applicationType, active, robotConfigured,
                configurationVersion, projectRevision, createdAt, updatedAt, TestEngine.ROBOT_FRAMEWORK);
    }
}
