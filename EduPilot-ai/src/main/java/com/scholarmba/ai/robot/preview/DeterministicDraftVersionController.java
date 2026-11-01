package com.scholarmba.ai.robot.preview;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/test-projects/{projectId}/scenarios/{scenarioId}/versions")
public class DeterministicDraftVersionController {
    private final DeterministicDraftVersionCreationService versions;

    public DeterministicDraftVersionController(DeterministicDraftVersionCreationService versions) {
        this.versions = versions;
    }

    @PostMapping("/from-deterministic-preview")
    public DraftScenarioCreationService.DraftReceipt create(@PathVariable UUID projectId,
            @PathVariable UUID scenarioId, @Valid @RequestBody DeterministicVersionDraftRequest body,
            HttpServletRequest request) {
        DeterministicDraftScenarioController.rejectIdentityHeaders(request);
        return versions.create(projectId, scenarioId, body);
    }
}
