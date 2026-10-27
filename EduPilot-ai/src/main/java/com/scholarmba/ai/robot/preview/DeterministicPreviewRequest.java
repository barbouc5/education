package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.scholarmba.ai.robot.specification.BusinessCapabilityType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/** Client input is limited to business fields and closed-registry capability identifiers. */
public record DeterministicPreviewRequest(
        @NotBlank @Size(max = 120) String name,
        @Size(max = 4000) String businessDescription,
        @NotEmpty @Size(min = 1, max = 25) List<@NotNull @Valid Step> steps) {

    @JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new PreviewException(400, "CLIENT_FIELD_FORBIDDEN");
    }

    public record Step(@NotNull BusinessCapabilityType capability,
                       @NotNull Map<@NotBlank @Size(max = 64) String, @NotNull @Size(max = 120) String> parameters) {
        @JsonAnySetter
        public void rejectUnknown(String name, Object value) {
            throw new PreviewException(400, "CLIENT_FIELD_FORBIDDEN");
        }
    }
}
