package com.scholarmba.ai.robot.scenario.preparation;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.scholarmba.ai.robot.preview.PreviewException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.scholarmba.ai.robot.scenario.preparation.PreparationContracts.*;

@RestController
@RequestMapping("/api/test-projects/{projectId}/scenarios/{scenarioId}/versions/{versionId}")
public class ScenarioPreparationController {
    private final ScenarioBusinessValidationService validations;
    private final ScenarioSourcePreparationService sources;
    public ScenarioPreparationController(ScenarioBusinessValidationService validations, ScenarioSourcePreparationService sources) {
        this.validations = validations; this.sources = sources;
    }
    @GetMapping("/business-validation/content")
    public Review review(@PathVariable UUID projectId, @PathVariable UUID scenarioId, @PathVariable UUID versionId,
            HttpServletRequest request) {
        rejectIdentityHeaders(request); return validations.review(projectId, scenarioId, versionId);
    }
    @PostMapping("/business-validation")
    public BusinessValidation validate(@PathVariable UUID projectId, @PathVariable UUID scenarioId, @PathVariable UUID versionId,
            @Valid @RequestBody ValidationRequest body, HttpServletRequest request) {
        rejectIdentityHeaders(request);
        return validations.validate(projectId, scenarioId, versionId, body.expectedContentHash(), body.idempotencyKey());
    }
    @PostMapping("/robot-source")
    public SourcePreparation prepare(@PathVariable UUID projectId, @PathVariable UUID scenarioId, @PathVariable UUID versionId,
            @Valid @RequestBody PreparationRequest body, HttpServletRequest request) {
        rejectIdentityHeaders(request);
        return sources.prepare(projectId, scenarioId, versionId, body.validationId(), body.expectedContentHash());
    }
    public static void rejectIdentityHeaders(HttpServletRequest request) {
        for (String name : Collections.list(request.getHeaderNames())) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.startsWith("x-") && !lower.equals("x-edupilot-admin-token")
                    && (lower.contains("actor") || lower.contains("user") || lower.contains("author") || lower.contains("permission") || lower.contains("role")))
                throw new PreviewException(400, "CLIENT_IDENTITY_FORBIDDEN");
        }
    }
    public record ValidationRequest(@NotNull @Pattern(regexp = "[0-9a-f]{64}") String expectedContentHash,
            @NotBlank @Size(max = 128) String idempotencyKey) {
        @JsonAnySetter public void rejectUnknown(String name, Object value) { throw new PreviewException(400, "CLIENT_FIELD_FORBIDDEN"); }
    }
    public record PreparationRequest(@NotNull UUID validationId, @NotNull @Pattern(regexp = "[0-9a-f]{64}") String expectedContentHash) {
        @JsonAnySetter public void rejectUnknown(String name, Object value) { throw new PreviewException(400, "CLIENT_FIELD_FORBIDDEN"); }
    }
}
