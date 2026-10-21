package com.scholarmba.robotrunner.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Pattern;

public record ExecutionRequest(
        @NotBlank
        @Size(max = 128)
        String suite,
        @NotBlank @Size(max = 500) @Pattern(regexp = "https?://[^\\s]+") String baseUrl
) {
}
