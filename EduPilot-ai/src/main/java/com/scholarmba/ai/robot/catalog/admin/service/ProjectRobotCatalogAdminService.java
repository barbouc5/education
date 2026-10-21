package com.scholarmba.ai.robot.catalog.admin.service;

import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.robot.catalog.admin.dto.CatalogMutationResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.CatalogValidationMutationResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.CatalogValidationResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.ProjectRobotCatalogAdminResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotCatalogStatusRequest;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotKeywordArgumentRequest;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotKeywordRequest;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotProfileRequest;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotResourceAssociationRequest;
import com.scholarmba.ai.robot.catalog.admin.dto.VersionedCatalogRequest;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeyword;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotResource;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.admin.model.RobotCatalogAdminException;
import com.scholarmba.ai.robot.catalog.admin.model.RobotCatalogItemNotFoundException;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotCatalogAdminRepository;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotCatalogAdminWriteRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class ProjectRobotCatalogAdminService {
    private static final Pattern ROBOT_VARIABLE = Pattern.compile("[$@&%]\\{");
    private static final Pattern SAFE_ROUTE = Pattern.compile("/[A-Za-z0-9/_-]*");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    private final TestProjectRepository projects;
    private final RobotCatalogAdminRepository reads;
    private final RobotCatalogAdminWriteRepository writes;
    private final ProjectRobotCatalogAdminReadService readService;
    private final ProjectRobotCatalogValidationService validationService;

    public ProjectRobotCatalogAdminService(TestProjectRepository projects, RobotCatalogAdminRepository reads,
                                           RobotCatalogAdminWriteRepository writes,
                                           ProjectRobotCatalogAdminReadService readService,
                                           ProjectRobotCatalogValidationService validationService) {
        this.projects = projects;
        this.reads = reads;
        this.writes = writes;
        this.readService = readService;
        this.validationService = validationService;
    }

    @Transactional
    public CatalogMutationResponse associateResource(UUID projectId, UUID resourceId,
                                                     RobotResourceAssociationRequest request) {
        requireProject(projectId);
        if (!writes.approvedResourceExists(resourceId))
            throw conflict("RESOURCE_NOT_APPROVED", "La ressource n'est pas approuvee");
        advance(projectId, request.expectedConfigurationVersion());
        try {
            writes.associateResource(projectId, resourceId, request.importOrder());
            writes.invalidate(projectId, true);
            return mutation(projectId);
        } catch (DataIntegrityViolationException exception) {
            throw conflict("RESOURCE_ORDER_CONFLICT", "L'ordre d'import est deja utilise");
        }
    }

    @Transactional
    public CatalogMutationResponse resourceStatus(UUID projectId, UUID resourceId, RobotCatalogStatusRequest request) {
        requireProject(projectId);
        requireAssociation(projectId, resourceId);
        if (!request.active()) requireNoDependencies(projectId, resourceId);
        if (request.active() && !writes.approvedResourceExists(resourceId))
            throw conflict("RESOURCE_NOT_APPROVED", "La ressource n'est pas approuvee");
        advance(projectId, request.expectedConfigurationVersion());
        writes.setResourceStatus(projectId, resourceId, request.active());
        writes.invalidate(projectId, true);
        return mutation(projectId);
    }

    /**
     * Records an externally deployed resource-file change without accepting file content, hashes or attestations
     * from the client. The actual file deployment is deliberately outside the AI API.
     */
    @Transactional
    public CatalogMutationResponse resourceContentChanged(UUID projectId, UUID resourceId,
                                                          VersionedCatalogRequest request) {
        requireProject(projectId);
        lockExpectedVersion(projectId, request.expectedConfigurationVersion());
        if (!writes.activeAssociatedResourceExists(projectId, resourceId)) {
            throw conflict("RESOURCE_NOT_ACTIVE_FOR_PROJECT", "La ressource n'est pas active et associee au projet");
        }
        List<UUID> otherActiveProjects = writes.lockOtherActiveProjectsUsingResource(projectId, resourceId);
        if (!otherActiveProjects.isEmpty()) {
            throw new RobotCatalogAdminException("RESOURCE_SHARED_BY_ACTIVE_CATALOG",
                    "La ressource est utilisee par un autre catalogue actif", otherActiveProjects.stream()
                    .map(UUID::toString).toList());
        }
        advance(projectId, request.expectedConfigurationVersion());
        if (!writes.clearPhysicalProof(resourceId)) {
            throw new RobotCatalogItemNotFoundException();
        }
        writes.invalidate(projectId, true);
        return mutation(projectId);
    }

    @Transactional
    public CatalogMutationResponse dissociateResource(UUID projectId, UUID resourceId,
                                                       VersionedCatalogRequest request) {
        requireProject(projectId);
        requireAssociation(projectId, resourceId);
        requireNoDependencies(projectId, resourceId);
        advance(projectId, request.expectedConfigurationVersion());
        writes.setResourceStatus(projectId, resourceId, false);
        writes.invalidate(projectId, true);
        return mutation(projectId);
    }

    @Transactional
    public CatalogMutationResponse createKeyword(UUID projectId, RobotKeywordRequest request) {
        requireProject(projectId);
        validateKeywordRequest(request);
        requireActiveAssociation(projectId, request.resourceId());
        advance(projectId, request.expectedConfigurationVersion());
        try {
            writes.insertKeyword(projectId, request, normalizedName(request.name()));
            writes.invalidate(projectId, false);
            return mutation(projectId);
        } catch (DataIntegrityViolationException exception) {
            throw conflict("KEYWORD_CONFLICT", "Nom ou ordre de mot-cle deja utilise");
        }
    }

    @Transactional
    public CatalogMutationResponse updateKeyword(UUID projectId, UUID keywordId, RobotKeywordRequest request) {
        requireProject(projectId);
        requireKeyword(projectId, keywordId);
        validateKeywordRequest(request);
        requireActiveAssociation(projectId, request.resourceId());
        advance(projectId, request.expectedConfigurationVersion());
        try {
            writes.updateKeyword(projectId, keywordId, request, normalizedName(request.name()));
            writes.invalidate(projectId, false);
            return mutation(projectId);
        } catch (DataIntegrityViolationException exception) {
            throw conflict("KEYWORD_CONFLICT", "Nom ou ordre de mot-cle deja utilise");
        }
    }

    @Transactional
    public CatalogMutationResponse keywordStatus(UUID projectId, UUID keywordId, RobotCatalogStatusRequest request) {
        requireProject(projectId);
        AdminRobotKeyword keyword = requireKeyword(projectId, keywordId);
        if (request.active()) requireActiveAssociation(projectId, keyword.resourceId());
        advance(projectId, request.expectedConfigurationVersion());
        writes.setKeywordStatus(projectId, keywordId, request.active());
        writes.invalidate(projectId, false);
        return mutation(projectId);
    }

    @Transactional
    public CatalogMutationResponse deleteKeyword(UUID projectId, UUID keywordId, VersionedCatalogRequest request) {
        return keywordStatus(projectId, keywordId,
                new RobotCatalogStatusRequest(false, request.expectedConfigurationVersion()));
    }

    @Transactional
    public CatalogMutationResponse updateProfile(UUID projectId, RobotProfileRequest request) {
        requireProject(projectId);
        if (!isSafeRobotName(request.testSetupKeyword()) || !isSafeRobotName(request.testTeardownKeyword())
                || !isSafeCell(request.catalogVersion()))
            throw invalid("PROFILE_INVALID", "Le profil Robot contient une valeur interdite");
        advance(projectId, request.expectedConfigurationVersion());
        writes.upsertProfile(projectId, request);
        writes.invalidate(projectId, false);
        return mutation(projectId);
    }

    @Transactional
    public CatalogValidationMutationResponse validate(UUID projectId, VersionedCatalogRequest request) {
        lockExpectedVersion(projectId, request.expectedConfigurationVersion());
        CatalogValidationResponse validation = validationService.validate(projectId);
        if (!validation.valid())
            throw new RobotCatalogAdminException("CATALOG_VALIDATION_FAILED",
                    "Le catalogue contient des erreurs bloquantes");
        if (reads.findProfile(projectId).isEmpty())
            throw conflict("CATALOG_PROFILE_MISSING", "Le profil Robot est absent");
        writes.markValidated(projectId, request.expectedConfigurationVersion());
        return new CatalogValidationMutationResponse(mutation(projectId), validationService.validate(projectId));
    }

    @Transactional
    public CatalogMutationResponse activate(UUID projectId, VersionedCatalogRequest request) {
        lockExpectedVersion(projectId, request.expectedConfigurationVersion());
        ProjectRobotCatalogAdminView view = readService.load(projectId);
        if (view.profile() == null || !Long.valueOf(view.configurationVersion())
                .equals(view.profile().validatedConfigurationVersion()))
            throw conflict("CATALOG_VALIDATION_OBSOLETE", "La configuration courante n'a pas ete validee");
        CatalogValidationResponse validation = validationService.validate(projectId);
        if (!validation.valid())
            throw new RobotCatalogAdminException("CATALOG_VALIDATION_FAILED",
                    "Le catalogue contient des erreurs bloquantes");
        List<String> unverified = view.resources().stream()
                .filter(resource -> Boolean.TRUE.equals(resource.associationActive()) && resource.registryActive())
                .filter(resource -> resource.sha256() == null || !SHA256.matcher(resource.sha256()).matches()
                        || resource.physicalVerifiedAt() == null)
                .map(AdminRobotResource::technicalKey).toList();
        if (!unverified.isEmpty())
            throw new RobotCatalogAdminException("RESOURCE_PHYSICAL_VERIFICATION_REQUIRED",
                    "L'activation exige une preuve controlee de presence, d'empreinte et d'imports surs", unverified);
        writes.activate(projectId);
        return mutation(projectId);
    }

    @Transactional
    public CatalogMutationResponse deactivate(UUID projectId, VersionedCatalogRequest request) {
        lockExpectedVersion(projectId, request.expectedConfigurationVersion());
        if (reads.findProfile(projectId).isEmpty())
            throw conflict("CATALOG_PROFILE_MISSING", "Le profil Robot est absent");
        writes.deactivate(projectId);
        return mutation(projectId);
    }

    private void validateKeywordRequest(RobotKeywordRequest request) {
        if (!isSafeRobotName(request.name()))
            throw invalid("KEYWORD_NAME_INVALID", "Nom de mot-cle Robot invalide");
        Set<Integer> positions = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (int index = 0; index < request.arguments().size(); index++) {
            RobotKeywordArgumentRequest argument = request.arguments().get(index);
            if (argument.position() != index || !positions.add(argument.position())
                    || !names.add(argument.name()) || !isSafeCell(argument.name()) || !argument.required()
                    || !("TEXT".equals(argument.type()) || "ROUTE".equals(argument.type())))
                throw invalid("KEYWORD_ARGUMENT_INVALID", "Arguments Robot incoherents ou dangereux");
            if ("ROUTE".equals(argument.type()) && argument.allowedValues().isEmpty())
                throw invalid("ROUTE_VALUES_REQUIRED", "Une route doit definir des valeurs autorisees");
            if ("TEXT".equals(argument.type()) && !argument.allowedValues().isEmpty())
                throw invalid("TEXT_VALUES_UNSUPPORTED", "Un argument TEXT ne doit pas definir de routes");
            Set<String> values = new HashSet<>();
            for (String value : argument.allowedValues()) {
                if (!isSafeCell(value) || !values.add(value)
                        || ("ROUTE".equals(argument.type()) && !SAFE_ROUTE.matcher(value).matches()))
                    throw invalid("ALLOWED_VALUE_INVALID", "Valeur autorisee invalide ou dangereuse");
            }
        }
    }

    private TestProject requireProject(UUID projectId) {
        return projects.findById(projectId).orElseThrow(ProjectNotFoundException::new);
    }

    private AdminRobotKeyword requireKeyword(UUID projectId, UUID keywordId) {
        return reads.findKeyword(projectId, keywordId).orElseThrow(RobotCatalogItemNotFoundException::new);
    }

    private void requireAssociation(UUID projectId, UUID resourceId) {
        if (!writes.associatedResourceExists(projectId, resourceId))
            throw new RobotCatalogItemNotFoundException();
    }

    private void requireActiveAssociation(UUID projectId, UUID resourceId) {
        if (!writes.activeAssociatedResourceExists(projectId, resourceId))
            throw conflict("KEYWORD_RESOURCE_NOT_APPROVED", "La ressource n'est pas active et associee au projet");
    }

    private void requireNoDependencies(UUID projectId, UUID resourceId) {
        List<String> dependencies = writes.activeKeywordDependencies(projectId, resourceId);
        if (!dependencies.isEmpty()) throw new RobotCatalogAdminException(
                "RESOURCE_IN_USE", "Des mots-cles actifs utilisent encore cette ressource", dependencies);
    }

    private void advance(UUID projectId, long expectedVersion) {
        if (!writes.advanceVersion(projectId, expectedVersion))
            throw conflict("CONFIGURATION_VERSION_CONFLICT", "La configuration a ete modifiee concurremment");
    }

    private void lockExpectedVersion(UUID projectId, long expectedVersion) {
        long current = writes.lockProjectVersion(projectId).orElseThrow(ProjectNotFoundException::new);
        if (current != expectedVersion)
            throw conflict("CONFIGURATION_VERSION_CONFLICT", "La configuration a ete modifiee concurremment");
    }

    private CatalogMutationResponse mutation(UUID projectId) {
        ProjectRobotCatalogAdminResponse response = readService.catalog(projectId);
        return new CatalogMutationResponse(projectId, response.configurationVersion(), response.state(),
                response.robotConfigured());
    }

    private String normalizedName(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                .replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    private boolean isSafeRobotName(String value) {
        return value != null && !value.isBlank() && value.equals(value.trim()) && value.length() <= 120
                && !value.contains("  ") && value.indexOf('|') < 0
                && value.chars().noneMatch(Character::isISOControl) && !ROBOT_VARIABLE.matcher(value).find();
    }

    private boolean isSafeCell(String value) {
        return value != null && !value.isBlank() && value.equals(value.trim()) && !value.contains("  ")
                && value.indexOf('|') < 0 && value.chars().noneMatch(Character::isISOControl)
                && !ROBOT_VARIABLE.matcher(value).find();
    }

    private RobotCatalogAdminException conflict(String code, String message) {
        return new RobotCatalogAdminException(code, message);
    }

    private RobotCatalogAdminException invalid(String code, String message) {
        return new RobotCatalogAdminException(code, message);
    }
}
