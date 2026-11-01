package com.scholarmba.ai.robot.catalog.project;

import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.robot.catalog.admin.service.ProjectRobotCatalogAdminReadService;
import com.scholarmba.ai.robot.catalog.certification.CatalogEligibilityResult;
import com.scholarmba.ai.robot.catalog.certification.CatalogEligibilityStatus;
import com.scholarmba.ai.robot.catalog.certification.CertifiedCatalogEligibilityService;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class ProjectRobotCatalogService {
    private static final Pattern SAFE_RESOURCE_PATH = Pattern.compile(
            "[A-Za-z0-9][A-Za-z0-9._/-]*\\.(?:robot|resource)"
    );
    private static final Pattern ROBOT_VARIABLE = Pattern.compile("[$@&%]\\{");
    private final TestProjectRepository projects;
    private final RobotResourceRepository resources;
    private final ProjectRobotKeywordRepository keywords;
    private final ProjectRobotProfileRepository profiles;
    private final ProjectRobotCatalogAdminReadService adminCatalogs;
    private final CertifiedCatalogEligibilityService eligibility;

    public ProjectRobotCatalogService(
            TestProjectRepository projects,
            RobotResourceRepository resources,
            ProjectRobotKeywordRepository keywords,
            ProjectRobotProfileRepository profiles,
            ProjectRobotCatalogAdminReadService adminCatalogs,
            CertifiedCatalogEligibilityService eligibility
    ) {
        this.projects = projects;
        this.resources = resources;
        this.keywords = keywords;
        this.profiles = profiles;
        this.adminCatalogs = adminCatalogs;
        this.eligibility = eligibility;
    }

    @Transactional(readOnly = true)
    public Optional<ProjectRobotCatalogSnapshot> findByProjectId(UUID projectId) {
        TestProject project = projects.findById(projectId).orElseThrow(ProjectNotFoundException::new);
        Optional<ProjectRobotProfile> profile = profiles.findByProjectId(projectId);
        if (profile.isEmpty()) return Optional.empty();

        List<ProjectRobotResource> activeResources = resources.findActiveByProjectId(projectId);
        List<ProjectRobotKeyword> activeKeywords = keywords.findActiveByProjectId(projectId);
        return Optional.of(new ProjectRobotCatalogSnapshot(
                project.id(),
                project.configurationVersion(),
                profile.orElseThrow(),
                activeResources,
                activeKeywords
        ));
    }

    @Transactional(readOnly = true)
    public ProjectRobotCatalogSnapshot loadRequiredForGeneration(UUID projectId) {
        TestProject project = projects.findById(projectId).orElseThrow(ProjectNotFoundException::new);
        Optional<ProjectRobotProfile> profile = profiles.findByProjectId(projectId);
        if (profile.isEmpty()) {
            throw unavailable("Aucun catalogue Robot configure pour ce projet", project.configurationVersion());
        }
        ProjectRobotCatalogSnapshot snapshot = new ProjectRobotCatalogSnapshot(project.id(),
                project.configurationVersion(), profile.orElseThrow(), resources.findActiveByProjectId(projectId),
                keywords.findActiveByProjectId(projectId));
        validateForGeneration(snapshot);
        CatalogEligibilityResult result = eligibility.evaluate(projectId, snapshot, adminCatalogs.load(projectId));
        if (!result.eligible()) {
            throw new ProjectRobotCatalogUnavailableException(result.message(), result.status().name(),
                    snapshot.configurationVersion());
        }
        return snapshot;
    }

    private void validateForGeneration(ProjectRobotCatalogSnapshot snapshot) {
        ProjectRobotProfile profile = snapshot.profile();
        if (!profile.catalogConfigured() || !profile.resourcesConfigured()) {
            throw new ProjectRobotCatalogUnavailableException(
                    "Le catalogue Robot est incomplet ou inactif : preparation, certification physique V4 et activation requises",
                    CatalogEligibilityStatus.CATALOG_PROFILE_INACTIVE.name(), snapshot.configurationVersion());
        }
        if (profile.catalogVersion() == null || profile.catalogVersion().isBlank()
                || !isSafeRobotName(profile.testSetupKeyword())
                || !isSafeRobotName(profile.testTeardownKeyword())) {
            throw unavailable("Le profil Robot du projet est invalide", snapshot.configurationVersion());
        }
        if (snapshot.resources().isEmpty() || snapshot.keywords().isEmpty()) {
            throw unavailable("Le catalogue Robot actif du projet est vide", snapshot.configurationVersion());
        }

        Set<UUID> resourceIds = new HashSet<>();
        for (ProjectRobotResource resource : snapshot.resources()) {
            if (!resourceIds.add(resource.id()) || !isSafeResourcePath(resource.relativePath())) {
                throw unavailable("Une ressource Robot autorisee est invalide", snapshot.configurationVersion());
            }
        }
        for (ProjectRobotKeyword keyword : snapshot.keywords()) {
            if (!resourceIds.contains(keyword.resourceId()) || !isSafeRobotName(keyword.name())) {
                throw unavailable("Un mot-cle Robot autorise est invalide", snapshot.configurationVersion());
            }
            int expectedPosition = 0;
            for (ProjectRobotKeywordArgument argument : keyword.arguments()) {
                if (argument.position() != expectedPosition++ || !argument.required()
                        || argument.maxLength() < 1 || argument.maxLength() > 200
                        || !("TEXT".equals(argument.type()) || "ROUTE".equals(argument.type()))
                        || ("ROUTE".equals(argument.type()) && argument.allowedValues().isEmpty())) {
                    throw unavailable("Les arguments d'un mot-cle Robot sont invalides", snapshot.configurationVersion());
                }
            }
        }
    }

    private boolean isSafeResourcePath(String value) {
        if (value == null || !SAFE_RESOURCE_PATH.matcher(value).matches()
                || value.startsWith("/") || value.contains("\\")) return false;
        try {
            java.nio.file.Path path = java.nio.file.Path.of(value).normalize();
            return !path.isAbsolute() && !path.startsWith("..") && value.equals(path.toString().replace('\\', '/'));
        } catch (java.nio.file.InvalidPathException exception) {
            return false;
        }
    }

    private boolean isSafeRobotName(String value) {
        return value != null && !value.isBlank() && value.equals(value.trim())
                && value.length() <= 120 && !value.contains("  ") && value.indexOf('|') < 0
                && value.chars().noneMatch(Character::isISOControl)
                && !ROBOT_VARIABLE.matcher(value).find();
    }

    private ProjectRobotCatalogUnavailableException unavailable(String message, long configurationVersion) {
        return new ProjectRobotCatalogUnavailableException(message,
                CatalogEligibilityStatus.CATALOG_CONFIGURATION_INVALID.name(), configurationVersion);
    }
}
