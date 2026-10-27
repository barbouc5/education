package com.scholarmba.ai.robot.execution.dto;

import java.util.List;
import java.util.UUID;

/** Internal Java contract; every field originates from deterministic admission, never from the REST caller. */
public record VerifiedRobotExecutionSpec(UUID authorizationId, String suiteReference, String suiteSha256,
        long suiteBytes, List<ResourceExpectation> resources, String imageDigest, String baseUrl,
        java.time.Instant validUntil) {
    public VerifiedRobotExecutionSpec {
        resources = List.copyOf(resources);
    }
    public VerifiedRobotExecutionSpec(UUID id, String reference, String hash, long size,
            List<ResourceExpectation> resources, String image, String url) {
        this(id, reference, hash, size, resources, image, url, java.time.Instant.now().plusSeconds(30));
    }
    public record ResourceExpectation(String relativePath, String sha256) { }
}
