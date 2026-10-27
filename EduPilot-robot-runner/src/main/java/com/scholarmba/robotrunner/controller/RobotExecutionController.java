package com.scholarmba.robotrunner.controller;

import com.scholarmba.robotrunner.model.ExecutionRequest;
import com.scholarmba.robotrunner.model.ExecutionResponse;
import com.scholarmba.robotrunner.model.ReportType;
import com.scholarmba.robotrunner.model.VerifiedExecutionRequest;
import com.scholarmba.robotrunner.service.RobotExecutionService;
import jakarta.validation.Valid;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/executions")
public class RobotExecutionController {

    private final RobotExecutionService executionService;

    public RobotExecutionController(RobotExecutionService executionService) {
        this.executionService = executionService;
    }

    @PostMapping
    ResponseEntity<ExecutionResponse> start(@Valid @RequestBody ExecutionRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(executionService.start(request.suite(), request.baseUrl()));
    }

    @PostMapping("/verified")
    ResponseEntity<ExecutionResponse> startVerified(@Valid @RequestBody VerifiedExecutionRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(executionService.startVerified(request));
    }

    @GetMapping("/{id}")
    ExecutionResponse get(@PathVariable UUID id) {
        return executionService.get(id);
    }

    @GetMapping("/{id}/reports/{type}")
    ResponseEntity<Resource> report(@PathVariable UUID id, @PathVariable String type) {
        ReportType reportType = ReportType.fromPath(type);
        Resource report = executionService.report(id, reportType);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(reportType.mediaType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + reportType.fileName() + "\"")
                .body(report);
    }
}
