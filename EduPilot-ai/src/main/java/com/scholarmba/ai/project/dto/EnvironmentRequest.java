package com.scholarmba.ai.project.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record EnvironmentRequest(
        @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{1,19}") String code,
        @NotBlank @Size(max = 80) String name,
        @NotBlank @Size(max = 500) String browserBaseUrl,
        @NotBlank @Size(max = 500) String runnerBaseUrl,
        boolean active
) {
}
