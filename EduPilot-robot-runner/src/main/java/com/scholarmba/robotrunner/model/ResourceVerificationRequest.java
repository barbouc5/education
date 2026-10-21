package com.scholarmba.robotrunner.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Manifest declaratif; les chemins sont resolus dans le volume Runner. */
public record ResourceVerificationRequest(
        @NotEmpty @Size(max = 20) List<@Valid ResourceExpectation> resources,
        @NotEmpty @Size(max = 200) List<@Valid KeywordExpectation> keywords
) {
    public record ResourceExpectation(@NotBlank @Size(max = 240) String relativePath) { }
    public record KeywordExpectation(@NotBlank @Size(max = 120) String name,
                                     @NotNull @Size(max = 10) List<@Valid ArgumentExpectation> arguments) { }
    public record ArgumentExpectation(@NotBlank @Size(max = 80) String name) { }
}
