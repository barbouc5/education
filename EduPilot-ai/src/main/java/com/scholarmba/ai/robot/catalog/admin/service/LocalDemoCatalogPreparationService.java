package com.scholarmba.ai.robot.catalog.admin.service;

import com.scholarmba.ai.robot.catalog.admin.dto.LocalCatalogPreparationResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.ProjectRobotCatalogAdminResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.VersionedCatalogRequest;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.admin.model.RobotCatalogAdminException;
import com.scholarmba.ai.robot.catalog.certification.CertificationException;
import com.scholarmba.ai.robot.catalog.certification.RobotCatalogCertificationService;
import com.scholarmba.ai.robot.catalog.certification.RobotCatalogPhysicalProofService;
import com.scholarmba.ai.robot.catalog.certification.CatalogEligibilityStatus;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.core.env.Environment;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Local-only, fixed-project composition of the ordinary V4 catalogue preparation steps. */
@Service
@Profile("local")
@ConditionalOnProperty(name = "edupilot.local.catalog-preparation.enabled", havingValue = "true")
public class LocalDemoCatalogPreparationService {
    private static final Logger LOGGER = LoggerFactory.getLogger(LocalDemoCatalogPreparationService.class);
    private static final Set<String> LOCAL_PROFILES = Set.of("local", "test");
    private final UUID demoProjectId;
    private final ProjectRobotCatalogAdminReadService read;
    private final ProjectRobotCatalogValidationService validation;
    private final ProjectRobotCatalogAdminService admin;
    private final RobotCatalogCertificationService certification;
    private final RobotCatalogPhysicalProofService physicalProof;
    private final ProjectRobotCatalogService generationCatalog;
    private final Environment environment;

    public LocalDemoCatalogPreparationService(
            @Value("${edupilot.local.catalog-preparation.demo-project-id:00000000-0000-0000-0000-000000000001}") UUID demoProjectId,
            ProjectRobotCatalogAdminReadService read,
            ProjectRobotCatalogValidationService validation,
            ProjectRobotCatalogAdminService admin,
            RobotCatalogCertificationService certification,
            RobotCatalogPhysicalProofService physicalProof,
            ProjectRobotCatalogService generationCatalog,
            Environment environment) {
        this.demoProjectId = demoProjectId;
        this.read = read;
        this.validation = validation;
        this.admin = admin;
        this.certification = certification;
        this.physicalProof = physicalProof;
        this.generationCatalog = generationCatalog;
        this.environment = environment;
    }

    /** Serializes repeated local clicks in this single-instance development service. */
    public synchronized LocalCatalogPreparationResponse prepare(UUID projectId) {
        Set<String> activeProfiles = Set.of(environment.getActiveProfiles());
        if (!activeProfiles.contains("local") || !LOCAL_PROFILES.containsAll(activeProfiles))
            throw new IllegalStateException("LOCAL_CATALOG_PREPARATION_DISABLED");
        if (!demoProjectId.equals(projectId)) {
            throw new IllegalArgumentException("LOCAL_DEMO_PROJECT_ONLY");
        }

        return prepareConfiguredProject(projectId);
    }

    /** Same V4 workflow for independently configured projects; caller enforces project authorization. */
    public synchronized LocalCatalogPreparationResponse prepareConfiguredProject(UUID projectId) {
        Set<String> activeProfiles = Set.of(environment.getActiveProfiles());
        if (!activeProfiles.contains("local") || !LOCAL_PROFILES.containsAll(activeProfiles))
            throw new IllegalStateException("LOCAL_CATALOG_PREPARATION_DISABLED");
        ProjectRobotCatalogAdminView view = read.load(projectId);
        var logical = validation.validate(projectId);
        List<LocalCatalogPreparationResponse.Step> steps = new ArrayList<>();
        if (!logical.valid()) {
            steps.add(step("logicalValidation", "BLOCKED", "La configuration logique comporte des erreurs."));
            return result(projectId, view.configurationVersion(), "BLOCKED", false, steps,
                    "CATALOG_VALIDATION_FAILED", "Corrigez les erreurs de validation logique avant la certification.", logical);
        }

        try {
            try {
                generationCatalog.loadRequiredForGeneration(projectId);
                steps.add(step("logicalValidation", "ALREADY_VALID", "Configuration logique valide."));
                steps.add(step("physicalCertification", "ALREADY_CERTIFIED", "Attestation V4 et preuves physiques courantes valides."));
                steps.add(step("activation", "ALREADY_ACTIVE", "Catalogue déjà admissible à la génération."));
                return result(projectId, view.configurationVersion(), "READY", true, steps, null, null, logical);
            } catch (ProjectRobotCatalogUnavailableException notReadyYet) {
                LOGGER.warn("Local catalogue preparation eligibility failed: project={}, configurationVersion={}, status={}",
                        projectId, view.configurationVersion(), notReadyYet.catalogEligibilityStatus());
                if (!canRepair(notReadyYet.catalogEligibilityStatus(), view.profile())) {
                    steps.add(step("eligibility", "BLOCKED", notReadyYet.getMessage()));
                    return result(projectId, view.configurationVersion(), "BLOCKED", false, steps,
                            notReadyYet.catalogEligibilityStatus(), notReadyYet.getMessage(), logical);
                }
            }

            long version = view.configurationVersion();
            if (view.profile() == null) {
                steps.add(step("logicalValidation", "BLOCKED", "Le profil Robot est absent."));
                return result(projectId, version, "BLOCKED", false, steps,
                        "CATALOG_PROFILE_MISSING", "Le profil Robot est absent.", logical);
            }

            if (!Long.valueOf(version).equals(view.profile().validatedConfigurationVersion())
                    || view.profile().validatedAt() == null) {
                admin.validate(projectId, new VersionedCatalogRequest(version));
            }
            steps.add(step("logicalValidation", "VERIFIED", "La configuration courante est valide."));

            certification.certify(projectId, version);
            physicalProof.apply(projectId, version);
            steps.add(step("physicalCertification", "VERIFIED",
                    "Le Runner a vérifié les ressources, leurs imports, leurs empreintes et les mots-clés, puis l’attestation V4 a été contrôlée."));

            ProjectRobotCatalogAdminView afterProof = read.load(projectId);
            boolean active = afterProof.profile() != null && afterProof.profile().catalogConfigured()
                    && afterProof.profile().resourcesConfigured()
                    && afterProof.profile().activatedAt() != null
                    && afterProof.profile().validatedAt() != null
                    && !afterProof.profile().activatedAt().isBefore(afterProof.profile().validatedAt())
                    && Long.valueOf(version).equals(afterProof.profile().validatedConfigurationVersion());
            if (!active) admin.activate(projectId, new VersionedCatalogRequest(version));
            steps.add(step("activation", active ? "ALREADY_ACTIVE" : "ACTIVATED",
                    active ? "Le catalogue était déjà activé." : "Le catalogue courant a été activé après la validation des preuves physiques."));

            generationCatalog.loadRequiredForGeneration(projectId);
            ProjectRobotCatalogAdminResponse current = read.catalog(projectId);
            return new LocalCatalogPreparationResponse(projectId, version, "READY", false, steps,
                    null, null, validation.validate(projectId), current);
        } catch (CertificationException exception) {
            return blocked(projectId, view.configurationVersion(), steps, exception.code,
                    "La certification physique V4 a échoué : " + exception.getMessage(), logical);
        } catch (RobotCatalogAdminException exception) {
                return blocked(projectId, view.configurationVersion(), steps, "CATALOG_PREPARATION_REJECTED",
                        exception.getMessage(), logical);
        } catch (RuntimeException exception) {
            if (exception instanceof ProjectRobotCatalogUnavailableException unavailable) {
                return blocked(projectId, view.configurationVersion(), steps,
                        unavailable.catalogEligibilityStatus() == null ? "CATALOG_NOT_ELIGIBLE" : unavailable.catalogEligibilityStatus(),
                        unavailable.getMessage(), logical);
            }
            throw exception;
        }
    }

    private boolean canRepair(String status, com.scholarmba.ai.robot.catalog.admin.model.AdminRobotProfile profile) {
        if (status == null) return profile != null && (!profile.catalogConfigured() || !profile.resourcesConfigured());
        return switch (status) {
            case "CATALOG_PROFILE_INACTIVE", "CATALOG_VALIDATION_MISSING", "CATALOG_VALIDATION_OBSOLETE",
                    "CATALOG_ACTIVATION_MISSING", "CATALOG_CERTIFICATION_MISSING", "CATALOG_CERTIFICATION_EXPIRED",
                    "CATALOG_CERTIFICATION_VERSION_MISMATCH", "CATALOG_PHYSICAL_PROOF_MISSING",
                    "CATALOG_PHYSICAL_PROOF_MISMATCH", "CATALOG_ATTESTATION_INVALID" -> true;
            default -> false;
        };
    }

    private LocalCatalogPreparationResponse blocked(UUID projectId, long version,
            List<LocalCatalogPreparationResponse.Step> steps, String code, String message,
            com.scholarmba.ai.robot.catalog.admin.dto.CatalogValidationResponse logical) {
        steps.add(step("preparation", "BLOCKED", message));
        return result(projectId, version, "BLOCKED", false, steps, code, message, logical);
    }

    private LocalCatalogPreparationResponse result(UUID projectId, long version, String status, boolean alreadyReady,
            List<LocalCatalogPreparationResponse.Step> steps, String code, String message,
            com.scholarmba.ai.robot.catalog.admin.dto.CatalogValidationResponse logical) {
        return new LocalCatalogPreparationResponse(projectId, version, status, alreadyReady, steps, code, message,
                logical, read.catalog(projectId));
    }

    private LocalCatalogPreparationResponse.Step step(String name, String status, String message) {
        return new LocalCatalogPreparationResponse.Step(name, status, message);
    }
}
