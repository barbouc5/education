package com.scholarmba.robotrunner.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record ResourceCertificationRequest(
        @NotNull UUID projectId,
        @Positive long configurationVersion,
        @NotBlank @Size(min = 32, max = 256) String nonce,
        @Valid @NotNull ResourceVerificationRequest manifest
) { }
