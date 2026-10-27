package com.scholarmba.ai.robot.scenario.controller;

import com.scholarmba.ai.robot.scenario.persistence.StoredRobotScenario;
import com.scholarmba.ai.robot.scenario.persistence.StoredRobotScenarioVersion;
import com.scholarmba.ai.robot.scenario.service.RobotScenarioManagementService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/test-projects/{projectId}/scenarios")
public class RobotScenarioManagementController {
    private final RobotScenarioManagementService service;
    public RobotScenarioManagementController(RobotScenarioManagementService service) { this.service = service; }

    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public ScenarioResponse create(@PathVariable UUID projectId, @Valid @RequestBody CreateScenarioRequest request) {
        return ScenarioResponse.from(service.create(projectId, request.businessName(), request.businessDescription(), request.planJson()));
    }
    @GetMapping public List<ScenarioResponse> list(@PathVariable UUID projectId) {
        return service.list(projectId).stream().map(ScenarioResponse::from).toList();
    }
    @GetMapping("/{scenarioId}") public ScenarioResponse get(@PathVariable UUID projectId, @PathVariable UUID scenarioId) {
        return ScenarioResponse.from(service.get(projectId, scenarioId));
    }
    @GetMapping("/{scenarioId}/versions") public List<ScenarioVersionSummaryResponse> versions(@PathVariable UUID projectId, @PathVariable UUID scenarioId) {
        return service.versions(projectId, scenarioId).stream().map(ScenarioVersionSummaryResponse::from).toList();
    }
    @GetMapping("/{scenarioId}/versions/{versionId}") public ScenarioVersionResponse version(@PathVariable UUID projectId,
            @PathVariable UUID scenarioId, @PathVariable UUID versionId) {
        return ScenarioVersionResponse.from(service.version(projectId, scenarioId, versionId));
    }
    @PostMapping("/{scenarioId}/versions") @ResponseStatus(HttpStatus.CREATED)
    public ScenarioVersionResponse createVersion(@PathVariable UUID projectId, @PathVariable UUID scenarioId,
            @Valid @RequestBody CreateScenarioVersionRequest request) {
        return ScenarioVersionResponse.from(service.createVersion(projectId, scenarioId, request.baseVersionId(),
                request.businessDescription(), request.planJson()));
    }
    @PostMapping("/{scenarioId}/versions/{versionId}/publish") public ScenarioVersionResponse publish(
            @PathVariable UUID projectId, @PathVariable UUID scenarioId, @PathVariable UUID versionId,
            @RequestBody(required = false) com.fasterxml.jackson.databind.JsonNode body,
            jakarta.servlet.http.HttpServletRequest request) {
        com.scholarmba.ai.robot.scenario.preparation.ScenarioPreparationController.rejectIdentityHeaders(request);
        if (body != null) throw new com.scholarmba.ai.robot.preview.PreviewException(400, "CLIENT_FIELD_FORBIDDEN");
        return ScenarioVersionResponse.from(service.publish(projectId, scenarioId, versionId));
    }
    @PostMapping("/{scenarioId}/archive") public ScenarioResponse archive(@PathVariable UUID projectId, @PathVariable UUID scenarioId) {
        return ScenarioResponse.from(service.archive(projectId, scenarioId));
    }

    public record CreateScenarioRequest(@NotBlank @Size(max = 160) String businessName,
                                        @NotBlank @Size(max = 4000) String businessDescription,
                                        @NotBlank @Size(max = 20000) String planJson) { }
    public record CreateScenarioVersionRequest(@NotNull UUID baseVersionId,
                                               @NotBlank @Size(max = 4000) String businessDescription,
                                               @NotBlank @Size(max = 20000) String planJson) { }
    public record ScenarioResponse(UUID id, UUID projectId, String businessName, String status, Instant createdAt, Instant updatedAt) {
        static ScenarioResponse from(StoredRobotScenario s) { return new ScenarioResponse(s.id(), s.projectId(), s.businessName(), s.status().name(), s.createdAt(), s.updatedAt()); }
    }
    public record ScenarioVersionSummaryResponse(UUID id, int versionNumber, long catalogConfigurationVersion,
                                                 String publicationStatus, String publishedSuiteReference, Instant publishedAt, Instant createdAt) {
        static ScenarioVersionSummaryResponse from(StoredRobotScenarioVersion v) { return new ScenarioVersionSummaryResponse(v.id(), v.versionNumber(), v.catalogConfigurationVersion(), v.publicationStatus().name(), v.publishedSuiteReference(), v.publishedAt(), v.createdAt()); }
    }
    public record ScenarioVersionResponse(UUID id, UUID scenarioId, UUID projectId, int versionNumber,
                                          String businessDescription, String robotPlanJson, String robotSource,
                                          String robotSourceSha256, long catalogConfigurationVersion,
                                          String publicationStatus, String publishedSuiteReference, Instant publishedAt, Instant createdAt) {
        static ScenarioVersionResponse from(StoredRobotScenarioVersion v) { return new ScenarioVersionResponse(v.id(), v.scenarioId(), v.projectId(), v.versionNumber(), v.businessDescription(), v.robotPlanJson(), v.robotSource(), v.robotSourceSha256(), v.catalogConfigurationVersion(), v.publicationStatus().name(), v.publishedSuiteReference(), v.publishedAt(), v.createdAt()); }
    }
}
