package com.scholarmba.ai.robot.execution.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Wire contract for POST /api/executions/verified. */
public record VerifiedRobotExecutionRequest(int schemaVersion, UUID authorizationId, Instant issuedAt,
        Instant expiresAt, String suiteReference, String suiteSha256, long suiteBytes,
        List<VerifiedRobotExecutionSpec.ResourceExpectation> resources, String imageDigest, String baseUrl, String signature) {
    public VerifiedRobotExecutionRequest {
        resources = List.copyOf(resources);
    }
}
