package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.robot.specification.TestSpecificationAnalysisService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/test-projects/{projectId}")
public class RobotPlanPreviewController {
    private final RobotPlanPreviewService previews;
    private final DraftScenarioCreationService drafts;
    private final TestSpecificationAnalysisService analysis;
    public RobotPlanPreviewController(RobotPlanPreviewService previews, DraftScenarioCreationService drafts,
            TestSpecificationAnalysisService analysis) { this.previews = previews; this.drafts = drafts; this.analysis = analysis; }

    @PostMapping("/test-specifications/previews")
    @ResponseStatus(HttpStatus.CREATED)
    public RobotPlanPreviewService.PreviewReceipt preview(@PathVariable UUID projectId,
            @Valid @RequestBody PreviewRequest body, HttpServletRequest request) {
        rejectIdentityHeaders(request);
        previews.authorize(projectId); // Before calling the model.
        return previews.store(projectId, analysis.analyzeWithEvidence(projectId, body.businessRequest()));
    }

    @PostMapping("/scenarios/from-preview")
    public DraftScenarioCreationService.DraftReceipt create(@PathVariable UUID projectId,
            @Valid @RequestBody DraftRequest body, HttpServletRequest request) {
        rejectIdentityHeaders(request);
        return drafts.create(projectId, body.previewId(), body.businessName(), body.businessDescription());
    }

    private void rejectIdentityHeaders(HttpServletRequest request) {
        for (String name : Collections.list(request.getHeaderNames())) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.startsWith("x-") && !lower.equals("x-edupilot-admin-token")
                    && (lower.contains("actor") || lower.contains("user") || lower.contains("author")
                        || lower.contains("permission") || lower.contains("role")))
                throw new PreviewException(400, "CLIENT_IDENTITY_FORBIDDEN");
        }
    }
    public record PreviewRequest(@NotBlank @Size(min = 10, max = 4000) String businessRequest) {
        @com.fasterxml.jackson.annotation.JsonAnySetter
        public void rejectUnknown(String name, Object value) { throw new PreviewException(400, "CLIENT_FIELD_FORBIDDEN"); }
    }
    public record DraftRequest(@NotNull UUID previewId, @NotBlank @Size(max = 160) String businessName,
            @NotBlank @Size(max = 4000) String businessDescription) {
        @com.fasterxml.jackson.annotation.JsonAnySetter
        public void rejectUnknown(String name, Object value) { throw new PreviewException(400, "CLIENT_FIELD_FORBIDDEN"); }
    }
}
