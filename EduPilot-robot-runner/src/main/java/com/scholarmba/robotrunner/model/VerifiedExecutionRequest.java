package com.scholarmba.robotrunner.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Signed metadata for an execution whose bytes are captured by the Runner before queuing. */
public record VerifiedExecutionRequest(
        int schemaVersion,
        @NotNull UUID authorizationId,
        @NotNull Instant issuedAt,
        @NotNull Instant expiresAt,
        @NotBlank @Size(max = 128) String suiteReference,
        @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String suiteSha256,
        @Positive long suiteBytes,
        @NotEmpty @Size(max = 64) List<@Valid ResourceExpectation> resources,
        @NotBlank @Pattern(regexp = "sha256:[0-9a-f]{64}") String imageDigest,
        @NotBlank @Size(max = 500) String baseUrl,
        @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String signature
) {
    public VerifiedExecutionRequest {
        resources = resources == null ? List.of() : List.copyOf(resources);
    }

    public record ResourceExpectation(
            @NotBlank @Size(max = 240) String relativePath,
            @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String sha256
    ) { }
}
