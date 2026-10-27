package com.scholarmba.ai.robot.scenario.provenance;

import com.scholarmba.ai.robot.scenario.preparation.ScenarioPreparationController;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/test-projects/{projectId}/scenarios/{scenarioId}/versions/{versionId}/provenance")
public class ScenarioProvenanceController {
    private final ScenarioProvenanceService service;
    public ScenarioProvenanceController(ScenarioProvenanceService service) { this.service = service; }
    @GetMapping
    public ScenarioProvenanceService.Receipt read(@PathVariable UUID projectId, @PathVariable UUID scenarioId,
            @PathVariable UUID versionId, HttpServletRequest request) {
        ScenarioPreparationController.rejectIdentityHeaders(request);
        return service.read(projectId, scenarioId, versionId);
    }
}
