package com.scholarmba.ai.robot.scenario.persistence;

import java.time.Instant;
import java.util.UUID;

public record StoredRobotExecution(UUID id, UUID scenarioVersionId, UUID projectId, UUID environmentId,
                                   UUID runnerExecutionId, RobotExecutionStatus status, Instant queuedAt,
                                   Instant startedAt, Instant finishedAt, Integer exitCode, String errorMessage,
                                   Instant createdAt, Instant updatedAt, UUID replayedFromExecutionId) {
    /** Compatibility constructor for callers compiled against the V5–V7 projection. */
    public StoredRobotExecution(UUID id, UUID scenarioVersionId, UUID projectId, UUID environmentId,
                                UUID runnerExecutionId, RobotExecutionStatus status, Instant queuedAt,
                                Instant startedAt, Instant finishedAt, Integer exitCode, String errorMessage,
                                Instant createdAt, Instant updatedAt) {
        this(id, scenarioVersionId, projectId, environmentId, runnerExecutionId, status, queuedAt, startedAt,
                finishedAt, exitCode, errorMessage, createdAt, updatedAt, null);
    }
}
