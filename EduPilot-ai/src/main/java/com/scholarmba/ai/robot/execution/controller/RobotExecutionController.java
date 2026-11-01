package com.scholarmba.ai.robot.execution.controller;

import com.scholarmba.ai.robot.execution.dto.RobotExecutionRequest;
import com.scholarmba.ai.robot.execution.dto.RobotExecutionResponse;
import com.scholarmba.ai.robot.execution.model.RobotReport;
import com.scholarmba.ai.robot.execution.model.RobotReportType;
import com.scholarmba.ai.robot.execution.service.RobotExecutionService;
import com.scholarmba.ai.project.service.TestProjectService;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/robot-executions")
public class RobotExecutionController {

    private final RobotExecutionService executionService;
    private final TestProjectService projectService;

    public RobotExecutionController(RobotExecutionService executionService, TestProjectService projectService) {
        this.executionService = executionService;
        this.projectService = projectService;
    }

    @PostMapping
    public ResponseEntity<RobotExecutionResponse> start(
            @Valid @RequestBody RobotExecutionRequest request
    ) {
        TestProjectService.ProjectEnvironmentContext context = projectService.resolveContext(
                request.getProjectId(), request.getEnvironmentId(), true
        );
        projectService.requireLocalPermission(context.project().id(), com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.EXECUTE_SCENARIO);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(executionService.start(
                request.getProjectId(), request.getSuite(), context.environment().runnerBaseUrl()
        ));
    }

    @GetMapping("/{id}")
    public RobotExecutionResponse get(@PathVariable UUID id) {
        return executionService.get(id);
    }

    @GetMapping("/{id}/reports/{type}")
    public ResponseEntity<byte[]> report(@PathVariable UUID id, @PathVariable String type) {
        RobotReportType reportType = RobotReportType.fromPath(type);
        RobotReport report = executionService.report(id, reportType);
        return ResponseEntity.ok()
                .contentType(reportType.mediaType())
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + reportType.fileName() + "\"")
                .body(report.content());
    }
}
