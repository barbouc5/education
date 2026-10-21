package com.scholarmba.ai.project.service;

import com.scholarmba.ai.project.dto.EnvironmentRequest;
import com.scholarmba.ai.project.dto.ProjectRequest;
import com.scholarmba.ai.project.model.ProjectConfigurationException;
import com.scholarmba.ai.project.model.ProjectConflictException;
import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.project.model.TestEnvironment;
import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.project.repository.TestEnvironmentRepository;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class TestProjectService {
    public static final String DEFAULT_PROJECT_KEY = "edupilot";
    public static final String DEFAULT_ENVIRONMENT_CODE = "LOCAL";

    private final TestProjectRepository projects;
    private final TestEnvironmentRepository environments;
    private final EnvironmentUrlValidator urlValidator;

    public TestProjectService(TestProjectRepository projects, TestEnvironmentRepository environments,
                              EnvironmentUrlValidator urlValidator) {
        this.projects = projects;
        this.environments = environments;
        this.urlValidator = urlValidator;
    }

    public List<TestProject> listProjects() { return projects.findAll(); }
    public TestProject getProject(UUID id) { return projects.findById(id).orElseThrow(ProjectNotFoundException::new); }
    public List<TestEnvironment> listEnvironments(UUID projectId) {
        getProject(projectId);
        return environments.findByProjectId(projectId);
    }

    @Transactional
    public TestProject createProject(ProjectRequest request) {
        try {
            Instant now = Instant.now();
            return projects.insert(new TestProject(UUID.randomUUID(), request.technicalKey(), request.name().trim(),
                    normalizeDescription(request.description()), request.applicationType(), request.active(), false,
                    1, now, now));
        } catch (DuplicateKeyException exception) {
            throw new ProjectConflictException("Identifiant technique déjà utilisé");
        }
    }

    @Transactional
    public TestProject updateProject(UUID id, ProjectRequest request) {
        TestProject current = getProject(id);
        if (!current.technicalKey().equals(request.technicalKey())) {
            throw new ProjectConfigurationException("L identifiant technique est immuable");
        }
        if (request.configurationVersion() == null) {
            throw new ProjectConfigurationException("Version de configuration obligatoire");
        }
        return projects.update(id, request.name().trim(), normalizeDescription(request.description()),
                request.applicationType(), request.active(), request.configurationVersion())
                .orElseThrow(() -> new ProjectConfigurationException("Configuration modifiee concurremment"));
    }

    @Transactional
    public TestEnvironment createEnvironment(UUID projectId, EnvironmentRequest request) {
        getProject(projectId);
        if (environments.findByProjectAndCode(projectId, request.code()).isPresent()) {
            throw new ProjectConfigurationException("Code d environnement deja utilise pour ce projet");
        }
        Instant now = Instant.now();
        return environments.insert(new TestEnvironment(UUID.randomUUID(), projectId, request.code(),
                request.name().trim(), urlValidator.validateBrowserUrl(request.browserBaseUrl()),
                urlValidator.validateRunnerUrl(request.runnerBaseUrl()), request.active(), now, now));
    }

    @Transactional
    public TestEnvironment updateEnvironment(UUID projectId, UUID environmentId, EnvironmentRequest request) {
        TestEnvironment current = environments.findById(environmentId).orElseThrow(ProjectNotFoundException::new);
        if (!current.projectId().equals(projectId)) throw new ProjectNotFoundException();
        if (!current.code().equals(request.code())) {
            throw new ProjectConfigurationException("Le code de l environnement est immuable");
        }
        return environments.update(environmentId, projectId, request.name().trim(),
                urlValidator.validateBrowserUrl(request.browserBaseUrl()),
                urlValidator.validateRunnerUrl(request.runnerBaseUrl()), request.active())
                .orElseThrow(ProjectNotFoundException::new);
    }

    public ProjectEnvironmentContext resolveContext(UUID projectId, UUID environmentId, boolean requireRobotReady) {
        TestProject project;
        TestEnvironment environment;
        if (projectId == null && environmentId == null) {
            project = projects.findByTechnicalKey(DEFAULT_PROJECT_KEY).orElseThrow(ProjectNotFoundException::new);
            environment = environments.findByProjectAndCode(project.id(), DEFAULT_ENVIRONMENT_CODE)
                    .orElseThrow(ProjectNotFoundException::new);
        } else if (projectId == null || environmentId == null) {
            throw new ProjectConfigurationException("Projet et environnement doivent etre fournis ensemble");
        } else {
            project = getProject(projectId);
            environment = environments.findById(environmentId).orElseThrow(ProjectNotFoundException::new);
            if (!environment.projectId().equals(project.id())) throw new ProjectNotFoundException();
        }
        if (!project.active() || !environment.active()) {
            throw new ProjectConfigurationException("Projet ou environnement inactif");
        }
        if (requireRobotReady && !project.robotConfigured()) {
            throw new ProjectConfigurationException("Ce projet n est pas encore configure pour Robot Framework");
        }
        return new ProjectEnvironmentContext(project, environment);
    }

    private String normalizeDescription(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public record ProjectEnvironmentContext(TestProject project, TestEnvironment environment) { }
}
