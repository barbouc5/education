package com.scholarmba.ai.robot.execution.dto;

import com.scholarmba.ai.robot.execution.model.RobotExecutionStatus;

import java.time.Instant;
import java.util.UUID;

public record RobotExecutionResponse(
        UUID id,
        String suite,
        RobotExecutionStatus status,
        Instant queuedAt,
        Instant startedAt,
        Instant finishedAt,
        Integer exitCode,
        String message
) {
}
