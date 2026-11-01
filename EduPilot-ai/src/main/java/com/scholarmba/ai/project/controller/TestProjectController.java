package com.scholarmba.ai.project.controller;

import com.scholarmba.ai.project.dto.EnvironmentRequest;
import com.scholarmba.ai.project.dto.EnvironmentResponse;
import com.scholarmba.ai.project.dto.ProjectRequest;
import com.scholarmba.ai.project.dto.ProjectResponse;
import com.scholarmba.ai.project.service.TestProjectService;
import com.scholarmba.ai.project.security.ProjectAccessGuard;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/test-projects")
public class TestProjectController {
    private final TestProjectService service;
    private final ProjectAccessGuard access;

    public TestProjectController(TestProjectService service, ProjectAccessGuard access) { this.service = service; this.access = access; }

    @GetMapping("/test-engines")
    public List<com.scholarmba.ai.project.dto.TestEngineResponse> testEngines() {
        return service.listAvailableTestEngines();
    }

    @GetMapping
    public List<ProjectResponse> list() {
        return service.listProjects().stream().map(ProjectResponse::from).toList();
    }

    @GetMapping("/{projectId}")
    public ProjectResponse get(@PathVariable UUID projectId) {
        return ProjectResponse.from(service.getProject(projectId));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ProjectResponse create(@Valid @RequestBody ProjectRequest request) {
        return ProjectResponse.from(service.createProject(request));
    }

    @PutMapping("/{projectId}")
    public ProjectResponse update(@PathVariable UUID projectId, @Valid @RequestBody ProjectRequest request) {
        return ProjectResponse.from(service.updateProject(projectId, request));
    }

    @GetMapping("/{projectId}/environments")
    public List<EnvironmentResponse> environments(@PathVariable UUID projectId) {
        access.requireAccess(projectId);
        return service.listEnvironments(projectId).stream().map(EnvironmentResponse::from).toList();
    }

    @PostMapping("/{projectId}/environments")
    @ResponseStatus(HttpStatus.CREATED)
    public EnvironmentResponse createEnvironment(@PathVariable UUID projectId,
                                                  @Valid @RequestBody EnvironmentRequest request) {
        return EnvironmentResponse.from(service.createEnvironment(projectId, request));
    }

    @PutMapping("/{projectId}/environments/{environmentId}")
    public EnvironmentResponse updateEnvironment(@PathVariable UUID projectId,
                                                  @PathVariable UUID environmentId,
                                                  @Valid @RequestBody EnvironmentRequest request) {
        return EnvironmentResponse.from(service.updateEnvironment(projectId, environmentId, request));
    }
}
