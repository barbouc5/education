package com.scholarmba.ai.robot.scenario.execution;

import com.scholarmba.ai.robot.execution.model.RobotReportType;
import com.scholarmba.ai.robot.scenario.persistence.StoredRobotExecution;
import com.scholarmba.ai.robot.scenario.persistence.StoredRobotExecutionReport;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.validation.annotation.Validated;
import java.util.List;
import java.util.UUID;
import java.time.Instant;
import com.scholarmba.ai.robot.scenario.persistence.RobotExecutionStatus;
import com.scholarmba.ai.project.security.ProjectAccessGuard;

@RestController
@Validated
@RequestMapping("/api/test-projects/{projectId}")
public class VersionedRobotExecutionController {
 private final VersionedRobotExecutionService service;
 private final ProjectAccessGuard access;
 public VersionedRobotExecutionController(VersionedRobotExecutionService service, ProjectAccessGuard access){this.service=service;this.access=access;}
 @PostMapping("/scenarios/{scenarioId}/versions/{versionId}/executions")
 public StoredRobotExecution start(@PathVariable UUID projectId,@PathVariable UUID scenarioId,@PathVariable UUID versionId,@RequestBody StartRequest request){return service.start(projectId,scenarioId,versionId,request.environmentId(),request.idempotencyKey());}
 @PostMapping("/robot-executions/{executionId}/replay")
 public ResponseEntity<StoredRobotExecution> replay(@PathVariable UUID projectId, @PathVariable UUID executionId,
    @Valid @RequestBody ReplayRequest request) {
   var result=service.replay(projectId,executionId,request.idempotencyKey());
   return ResponseEntity.status(result.created()?HttpStatus.CREATED:HttpStatus.OK).body(result.execution());
 }
 @GetMapping("/robot-executions/{executionId}") public StoredRobotExecution get(@PathVariable UUID projectId,@PathVariable UUID executionId){access.requireAccess(projectId);return service.get(projectId,executionId);}
 @GetMapping("/robot-executions/compare") public RobotExecutionComparison compare(@PathVariable UUID projectId,
    @RequestParam UUID left, @RequestParam UUID right) { access.requireAccess(projectId);return service.compare(projectId,left,right); }
 @GetMapping("/robot-executions") public RobotExecutionHistoryPage history(@PathVariable UUID projectId,
    @RequestParam(required=false) UUID scenarioId, @RequestParam(required=false) UUID versionId,
    @RequestParam(required=false) UUID environmentId, @RequestParam(required=false) RobotExecutionStatus status,
    @RequestParam(required=false) Instant from, @RequestParam(required=false) Instant to,
    @RequestParam(defaultValue="0") @jakarta.validation.constraints.Min(0) int page,
    @RequestParam(defaultValue="25") @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(100) int size,
    @RequestParam(defaultValue="queuedAt,desc") String sort) {
   access.requireAccess(projectId);return service.history(projectId,scenarioId,versionId,environmentId,status,from,to,page,size,sort);
 }
 @PostMapping("/robot-executions/{executionId}/refresh") public StoredRobotExecution refresh(@PathVariable UUID projectId,@PathVariable UUID executionId){access.requireAccess(projectId);return service.refresh(projectId,executionId);}
 @GetMapping("/scenarios/{scenarioId}/executions") public List<StoredRobotExecution> list(@PathVariable UUID projectId,@PathVariable UUID scenarioId){access.requireAccess(projectId);return service.list(projectId,scenarioId);}
 @GetMapping("/robot-executions/{executionId}/reports") public List<StoredRobotExecutionReport> reports(@PathVariable UUID projectId,@PathVariable UUID executionId){access.requireAccess(projectId);return service.reports(projectId,executionId);}
 @GetMapping("/robot-executions/{executionId}/reports/{type}") public ResponseEntity<byte[]> report(@PathVariable UUID projectId,@PathVariable UUID executionId,@PathVariable String type){access.requireAccess(projectId);var r=service.report(projectId,executionId,RobotReportType.fromPath(type));return ResponseEntity.ok().contentType(r.type().mediaType()).body(r.content());}
 public record StartRequest(@NotNull UUID environmentId, @NotBlank @Size(max=128) String idempotencyKey){}
 public record ReplayRequest(@NotBlank @Size(max=128) String idempotencyKey){}
}
