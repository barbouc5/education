package com.scholarmba.ai.robot.scenario.publication;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/test-projects/{projectId}/scenarios/{scenarioId}/versions/{versionId}")
public class ScenarioPublicationController {
    private final ScenarioPublicationService service;
    public ScenarioPublicationController(ScenarioPublicationService service) { this.service = service; }
    @GetMapping("/publication-operation")
    public PublicationContracts.Operation inspect(@PathVariable UUID projectId, @PathVariable UUID scenarioId,
            @PathVariable UUID versionId, HttpServletRequest request) {
        com.scholarmba.ai.robot.scenario.preparation.ScenarioPreparationController.rejectIdentityHeaders(request);
        return service.inspect(projectId, scenarioId, versionId);
    }
}
