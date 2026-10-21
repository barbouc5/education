package com.scholarmba.robotrunner.model;

import java.time.Instant;
import java.util.UUID;

public record ExecutionResponse(
        UUID id,
        String suite,
        ExecutionStatus status,
        Instant queuedAt,
        Instant startedAt,
        Instant finishedAt,
        Integer exitCode,
        String message
) {
}
