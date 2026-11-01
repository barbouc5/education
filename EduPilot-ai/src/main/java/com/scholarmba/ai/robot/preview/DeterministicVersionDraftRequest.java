package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record DeterministicVersionDraftRequest(@NotNull UUID previewId, @NotNull UUID baseVersionId,
        @NotBlank @Size(max = 4000) String businessDescription) {
    @JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new PreviewException(400, "CLIENT_FIELD_FORBIDDEN");
    }
}
