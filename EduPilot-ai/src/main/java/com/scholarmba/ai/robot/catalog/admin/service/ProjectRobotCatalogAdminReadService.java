package com.scholarmba.ai.robot.catalog.admin.service;

import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.robot.catalog.admin.dto.ProjectRobotCatalogAdminResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotKeywordAdminResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotProfileAdminResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotResourceAdminResponse;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.admin.model.RobotCatalogItemNotFoundException;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotCatalogAdminRepository;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotResourceRegistryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class ProjectRobotCatalogAdminReadService {
    private final TestProjectRepository projects;
    private final RobotCatalogAdminRepository catalogs;
    private final RobotResourceRegistryRepository registry;

    public ProjectRobotCatalogAdminReadService(TestProjectRepository projects, RobotCatalogAdminRepository catalogs,
                                               RobotResourceRegistryRepository registry) {
        this.projects = projects;
        this.catalogs = catalogs;
        this.registry = registry;
    }

    @Transactional(readOnly = true)
    public ProjectRobotCatalogAdminView load(UUID projectId) {
        TestProject project = projects.findById(projectId).orElseThrow(ProjectNotFoundException::new);
        return new ProjectRobotCatalogAdminView(projectId, project.configurationVersion(), project.robotConfigured(),
                catalogs.findProfile(projectId).orElse(null), catalogs.findAssociatedResources(projectId),
                catalogs.findKeywords(projectId));
    }

    @Transactional(readOnly = true)
    public ProjectRobotCatalogAdminResponse catalog(UUID projectId) {
        ProjectRobotCatalogAdminView view = load(projectId);
        boolean currentValidation = view.profile() != null
                && Long.valueOf(view.configurationVersion()).equals(view.profile().validatedConfigurationVersion());
        String state = view.profile() == null ? "ABSENT"
                : view.profile().catalogConfigured() && view.profile().resourcesConfigured()
                        && view.profile().activatedAt() != null && currentValidation ? "ACTIVE"
                : currentValidation ? "VALIDATED" : "DRAFT";
        String executionState = view.robotConfigured() && "ACTIVE".equals(state)
                ? "EXECUTABLE" : "NON_EXECUTABLE";
        return new ProjectRobotCatalogAdminResponse(view.projectId(), view.configurationVersion(), state,
                executionState, view.robotConfigured(),
                view.profile() == null ? null : RobotProfileAdminResponse.from(view.profile()),
                view.resources().stream().map(RobotResourceAdminResponse::from).toList(),
                view.keywords().stream().map(RobotKeywordAdminResponse::from).toList());
    }

    @Transactional(readOnly = true)
    public List<RobotResourceAdminResponse> approvedResources(UUID projectId) {
        projects.findById(projectId).orElseThrow(ProjectNotFoundException::new);
        return registry.findAllForProject(projectId).stream().map(RobotResourceAdminResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public RobotKeywordAdminResponse keyword(UUID projectId, UUID keywordId) {
        projects.findById(projectId).orElseThrow(ProjectNotFoundException::new);
        return catalogs.findKeyword(projectId, keywordId).map(RobotKeywordAdminResponse::from)
                .orElseThrow(RobotCatalogItemNotFoundException::new);
    }
}
