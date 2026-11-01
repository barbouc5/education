package com.scholarmba.ai.project.service;

import com.scholarmba.ai.project.dto.EnvironmentRequest;
import com.scholarmba.ai.project.dto.ProjectRequest;
import com.scholarmba.ai.project.model.ProjectConfigurationException;
import com.scholarmba.ai.project.model.ProjectConflictException;
import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.project.model.ProjectRevisionConflictException;
import com.scholarmba.ai.project.model.TestEnvironment;
import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.project.repository.TestEnvironmentRepository;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.beans.factory.annotation.Autowired;
import com.scholarmba.ai.project.security.LocalProjectPermissionService;
import com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission;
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
    private final LocalProjectPermissionService permissions;
    private final com.scholarmba.ai.robot.catalog.admin.service.StandardRobotCatalogProvisioning provisioning;

    public TestProjectService(TestProjectRepository projects, TestEnvironmentRepository environments,
                              EnvironmentUrlValidator urlValidator) {
        this(projects, environments, urlValidator, null);
    }

    public TestProjectService(TestProjectRepository projects, TestEnvironmentRepository environments,
                              EnvironmentUrlValidator urlValidator, LocalProjectPermissionService permissions) {
        this(projects, environments, urlValidator, permissions, null);
    }

    @Autowired
    public TestProjectService(TestProjectRepository projects, TestEnvironmentRepository environments,
                              EnvironmentUrlValidator urlValidator, LocalProjectPermissionService permissions,
                              com.scholarmba.ai.robot.catalog.admin.service.StandardRobotCatalogProvisioning provisioning) {
        this.provisioning = provisioning;
        this.permissions = permissions;
        this.projects = projects;
        this.environments = environments;
        this.urlValidator = urlValidator;
    }

    public List<com.scholarmba.ai.project.dto.TestEngineResponse> listAvailableTestEngines() {
        return projects.findAvailableTestEngines();
    }

    public List<TestProject> listProjects() { return projects.findAll().stream().filter(p -> permissions == null || permissions.canAccess(p.id())).toList(); }
    public TestProject getProject(UUID id) { requireLocalPermission(id, Permission.PROJECT_ACCESS); return projects.findById(id).orElseThrow(ProjectNotFoundException::new); }
    public List<TestEnvironment> listEnvironments(UUID projectId) {
        getProject(projectId);
        return environments.findByProjectId(projectId);
    }

    @Transactional
    public TestProject createProject(ProjectRequest request) {
        if (permissions != null) permissions.beforeCreation();
        var engine = com.scholarmba.ai.project.model.TestEngine.forCreation(request.testEngine());
        if (!projects.lockAvailableTestEngine(engine)) {
            throw new com.scholarmba.ai.project.model.ProjectTestEngineException(false);
        }
        TestProject created;
        try {
            Instant now = Instant.now();
            created = projects.insert(new TestProject(UUID.randomUUID(), request.technicalKey(), request.name().trim(),
                    normalizeDescription(request.description()), request.applicationType(), request.active(), false,
                    1, 1, now, now, engine));
        } catch (DuplicateKeyException exception) {
            throw new ProjectConflictException("Identifiant technique déjà utilisé");
        }
        if (permissions != null) permissions.created(created.id()); // same transaction; failure rolls back insertion
        if (provisioning != null) {
            provisioning.initializeIfAbsent(created.id()); // atomic configuration; physical I/O runs after commit
            return projects.findById(created.id()).orElseThrow(ProjectNotFoundException::new);
        }
        return created;
    }

    @Transactional
    public TestProject updateProject(UUID id, ProjectRequest request) {
        TestProject current = getProject(id);
        if (request.testEngine() != null && !current.testEngine().name().equals(request.testEngine())) {
            throw new com.scholarmba.ai.project.model.ProjectTestEngineException(true);
        }
        if (!current.technicalKey().equals(request.technicalKey())) {
            throw new ProjectConfigurationException("L identifiant technique est immuable");
        }
        if (request.projectRevision() == null) {
            throw new ProjectConfigurationException("Révision du projet obligatoire : rechargez le projet");
        }
        return projects.update(id, request.name().trim(), normalizeDescription(request.description()),
                request.applicationType(), request.active(), request.projectRevision())
                .orElseThrow(() -> new ProjectRevisionConflictException());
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
        requireLocalPermission(projectId, Permission.PROJECT_ACCESS);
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
        requireLocalPermission(project.id(), Permission.PROJECT_ACCESS);
        if (!project.active() || !environment.active()) {
            throw new ProjectConfigurationException("Projet ou environnement inactif");
        }
        if (requireRobotReady && !project.robotConfigured()) {
            throw new ProjectConfigurationException("Ce projet n est pas encore configure pour Robot Framework");
        }
        return new ProjectEnvironmentContext(project, environment);
    }

    public void requireLocalPermission(UUID project, Permission permission) {
        if (permissions != null) permissions.require(project, permission);
    }

    private String normalizeDescription(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public record ProjectEnvironmentContext(TestProject project, TestEnvironment environment) { }
}
