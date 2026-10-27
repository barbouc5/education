package com.scholarmba.ai.robot.scenario.audit;

import com.scholarmba.ai.robot.scenario.preparation.ScenarioPreparationController;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/test-projects/{projectId}/scenarios/{scenarioId}/versions/{versionId}/preparation-audits")
public class ScenarioPreparationAuditController {
    private final ScenarioPreparationAuditService service;
    public ScenarioPreparationAuditController(ScenarioPreparationAuditService service) { this.service = service; }
    @GetMapping
    public ScenarioPreparationAuditService.Receipt read(@PathVariable UUID projectId, @PathVariable UUID scenarioId,
            @PathVariable UUID versionId, HttpServletRequest request) {
        ScenarioPreparationController.rejectIdentityHeaders(request);
        return service.read(projectId, scenarioId, versionId);
    }
}
