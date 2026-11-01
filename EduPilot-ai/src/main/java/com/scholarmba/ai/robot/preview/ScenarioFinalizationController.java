package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.robot.scenario.preparation.ScenarioPreparationController;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/test-projects/{projectId}")
public class ScenarioFinalizationController {
    private final ScenarioFinalizationService service;
    public ScenarioFinalizationController(ScenarioFinalizationService service){this.service=service;}
    @PostMapping("/scenario-finalization-drafts") @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public DraftScenarioCreationService.DraftReceipt create(@PathVariable UUID projectId,@RequestBody ScenarioFinalizationService.Create body,HttpServletRequest request){
        ScenarioPreparationController.rejectIdentityHeaders(request);return service.create(projectId,body);
    }
    @GetMapping("/scenarios/{scenarioId}/versions/{versionId}/finalization")
    public ScenarioFinalizationService.View read(@PathVariable UUID projectId,@PathVariable UUID scenarioId,@PathVariable UUID versionId,HttpServletRequest request){
        ScenarioPreparationController.rejectIdentityHeaders(request);return service.read(projectId,scenarioId,versionId);
    }
    @PutMapping("/scenarios/{scenarioId}/versions/{versionId}/finalization")
    public ScenarioFinalizationService.View save(@PathVariable UUID projectId,@PathVariable UUID scenarioId,@PathVariable UUID versionId,@RequestBody ScenarioFinalizationService.Save body,HttpServletRequest request){
        ScenarioPreparationController.rejectIdentityHeaders(request);return service.save(projectId,scenarioId,versionId,body);
    }
    @PostMapping("/scenarios/{scenarioId}/versions/{versionId}/finalization/proposals")
    public ScenarioFinalizationService.Proposal propose(@PathVariable UUID projectId,@PathVariable UUID scenarioId,@PathVariable UUID versionId,@RequestBody ScenarioFinalizationService.ProposalRequest body,HttpServletRequest request){
        ScenarioPreparationController.rejectIdentityHeaders(request);return service.propose(projectId,scenarioId,versionId,body);
    }
    @PostMapping("/scenarios/{scenarioId}/versions/{versionId}/finalization/accept")
    public ScenarioFinalizationService.View accept(@PathVariable UUID projectId,@PathVariable UUID scenarioId,@PathVariable UUID versionId,@RequestBody ScenarioFinalizationService.Accept body,HttpServletRequest request){
        ScenarioPreparationController.rejectIdentityHeaders(request);return service.accept(projectId,scenarioId,versionId,body);
    }
    @PostMapping("/scenarios/{scenarioId}/versions/{versionId}/finalization/preview-proposals")
    public ScenarioFinalizationService.Proposal importPreview(@PathVariable UUID projectId,@PathVariable UUID scenarioId,@PathVariable UUID versionId,@RequestBody ScenarioFinalizationService.ImportPreview body,HttpServletRequest request){
        ScenarioPreparationController.rejectIdentityHeaders(request);return service.importPreview(projectId,scenarioId,versionId,body);
    }
    @PostMapping("/scenarios/{scenarioId}/versions/{versionId}/finalization/compile")
    public ScenarioFinalizationService.View compile(@PathVariable UUID projectId,@PathVariable UUID scenarioId,@PathVariable UUID versionId,@RequestBody ScenarioFinalizationService.Compile body,HttpServletRequest request){
        ScenarioPreparationController.rejectIdentityHeaders(request);return service.compile(projectId,scenarioId,versionId,body);
    }
}
