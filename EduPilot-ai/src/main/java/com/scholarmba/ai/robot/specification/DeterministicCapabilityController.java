package com.scholarmba.ai.robot.specification;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.Locale;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/test-projects/{projectId}/deterministic-capabilities")
public class DeterministicCapabilityController {
    private final DeterministicCapabilityDiscoveryService discovery;

    public DeterministicCapabilityController(DeterministicCapabilityDiscoveryService discovery) {
        this.discovery = discovery;
    }

    @GetMapping
    public DeterministicCapabilityDiscoveryService.CapabilitiesResponse get(
            @PathVariable("projectId") UUID projectId, HttpServletRequest request) {
        rejectIdentityHeaders(request);
        return discovery.available(projectId);
    }

    private static void rejectIdentityHeaders(HttpServletRequest request) {
        for (String name : Collections.list(request.getHeaderNames())) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.startsWith("x-") && !lower.equals("x-edupilot-admin-token")
                    && (lower.contains("actor") || lower.contains("user") || lower.contains("author")
                        || lower.contains("permission") || lower.contains("role")))
                throw new com.scholarmba.ai.robot.preview.PreviewException(400, "CLIENT_IDENTITY_FORBIDDEN");
        }
    }
}
