package com.scholarmba.ai.robot.preview;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Collections;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/test-projects/{projectId}/deterministic-previews")
public class DeterministicPreviewController {
    private final DeterministicPreviewService previews;

    public DeterministicPreviewController(DeterministicPreviewService previews) {
        this.previews = previews;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DeterministicPreviewService.PreviewReceipt create(@PathVariable UUID projectId,
            @Valid @RequestBody DeterministicPreviewRequest body, HttpServletRequest request) {
        rejectIdentityHeaders(request);
        return previews.create(projectId, body);
    }

    private static void rejectIdentityHeaders(HttpServletRequest request) {
        for (String name : Collections.list(request.getHeaderNames())) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.startsWith("x-") && !lower.equals("x-edupilot-admin-token")
                    && (lower.contains("actor") || lower.contains("user") || lower.contains("author")
                        || lower.contains("permission") || lower.contains("role")))
                throw new PreviewException(400, "CLIENT_IDENTITY_FORBIDDEN");
        }
    }
}
