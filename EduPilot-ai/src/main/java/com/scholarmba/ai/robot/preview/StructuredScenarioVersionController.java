package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.robot.scenario.preparation.ScenarioPreparationController;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/test-projects/{projectId}/scenarios/{scenarioId}/versions/{versionId}")
public class StructuredScenarioVersionController {
    private final StructuredScenarioVersionService service;
    public StructuredScenarioVersionController(StructuredScenarioVersionService service) { this.service=service; }
    @GetMapping("/structured-edit")
    public StructuredScenarioVersionService.EditView read(@PathVariable UUID projectId,@PathVariable UUID scenarioId,
            @PathVariable UUID versionId,HttpServletRequest request) {
        ScenarioPreparationController.rejectIdentityHeaders(request);
        return service.read(projectId,scenarioId,versionId);
    }
    @PostMapping("/derive") @ResponseStatus(HttpStatus.CREATED)
    public DraftScenarioCreationService.DraftReceipt derive(@PathVariable UUID projectId,@PathVariable UUID scenarioId,
            @PathVariable UUID versionId,@RequestBody StructuredScenarioVersionService.Command body,HttpServletRequest request) {
        ScenarioPreparationController.rejectIdentityHeaders(request);
        return service.derive(projectId,scenarioId,versionId,body);
    }
    @PutMapping("/structured-edit")
    public StructuredScenarioVersionService.EditView save(@PathVariable UUID projectId,@PathVariable UUID scenarioId,
            @PathVariable UUID versionId,@RequestBody StructuredScenarioVersionService.Command body,HttpServletRequest request) {
        ScenarioPreparationController.rejectIdentityHeaders(request);
        return service.save(projectId,scenarioId,versionId,body);
    }
}
