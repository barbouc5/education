package com.scholarmba.ai.robot.catalog.project;

import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.robot.catalog.admin.service.ProjectRobotCatalogAdminReadService;
import com.scholarmba.ai.robot.catalog.admin.service.ProjectRobotCatalogValidationService;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Logical admission only: deliberately has no certification repository or external client. */
@Service
public class DesignCatalogService {
    private final TestProjectRepository projects;
    private final ProjectRobotCatalogService catalogs;
    private final ProjectRobotProfileRepository profiles;
    private final ProjectRobotCatalogAdminReadService admin;
    private final ProjectRobotCatalogValidationService validation;

    public DesignCatalogService(TestProjectRepository projects, ProjectRobotCatalogService catalogs,
            ProjectRobotProfileRepository profiles, ProjectRobotCatalogAdminReadService admin,
            ProjectRobotCatalogValidationService validation) {
        this.projects = projects; this.catalogs = catalogs; this.profiles = profiles;
        this.admin = admin; this.validation = validation;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ProjectRobotCatalogSnapshot loadRequiredForDesign(UUID projectId) {
        var project = projects.findById(projectId).orElseThrow(ProjectNotFoundException::new);
        long version = project.configurationVersion();
        if (!project.active()) throw refused("CATALOG_PROJECT_INACTIVE", "Le projet est inactif", version);
        if (!project.robotConfigured()) throw refused("CATALOG_PROJECT_ROBOT_NOT_CONFIGURED", "Le projet n'autorise pas la conception Robot", version);
        var view = admin.load(projectId);
        var profile = view.profile();
        if (!projectId.equals(view.projectId()) || view.configurationVersion() != version
                || profile != null && !projectId.equals(profile.projectId()))
            throw refused("CATALOG_PROJECT_MISMATCH", "Contexte projet incohérent", version);
        if (profile == null || profile.validatedAt() == null || profile.validatedConfigurationVersion() == null)
            throw refused("CATALOG_VALIDATION_MISSING", "Une validation logique explicite est nécessaire", version);
        if (profile.validatedConfigurationVersion() != version)
            throw refused("CATALOG_VALIDATION_OBSOLETE", "La validation logique concerne une autre version de configuration", version);
        if (!profiles.isDesignEnabled(projectId))
            throw refused("CATALOG_DESIGN_DISABLED", "La conception est désactivée pour ce catalogue", version);
        if (!validation.validate(projectId).valid())
            throw refused("CATALOG_CONFIGURATION_INVALID", "Le catalogue logique comporte des erreurs", version);
        var snapshot = catalogs.findByProjectId(projectId)
                .orElseThrow(() -> refused("CATALOG_CONFIGURATION_INVALID", "Le catalogue logique est absent", version));
        if (!projectId.equals(snapshot.projectId()) || snapshot.configurationVersion() != version)
            throw refused("CATALOG_PROJECT_MISMATCH", "Le snapshot ne correspond pas au projet courant", version);
        if (snapshot.resources().isEmpty() || snapshot.keywords().isEmpty())
            throw refused("CATALOG_CONFIGURATION_INVALID", "Le catalogue logique actif est vide", version);
        return LogicalCatalogSnapshot.from(snapshot).forMapping();
    }

    private ProjectRobotCatalogUnavailableException refused(String status, String message, long version) {
        return new ProjectRobotCatalogUnavailableException(message, status, version);
    }
}
