package com.scholarmba.ai.robot.catalog.admin.service;

import com.scholarmba.ai.robot.catalog.admin.dto.CatalogValidationIssueResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.CatalogValidationResponse;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeyword;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeywordArgument;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotResource;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotProfile;
import org.springframework.stereotype.Service;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class ProjectRobotCatalogValidationService {
    private static final Pattern SAFE_RESOURCE_PATH = Pattern.compile(
            "[A-Za-z0-9][A-Za-z0-9._/-]*\\.(?:robot|resource)");
    private static final Pattern ROBOT_VARIABLE = Pattern.compile("[$@&%]\\{");
    private static final List<String> UNVERIFIED = List.of(
            "RESOURCE_PHYSICAL_EXISTENCE",
            "RESOURCE_CONTENT_SHA256",
            "RESOURCE_TRANSITIVE_IMPORTS"
    );
    private final ProjectRobotCatalogAdminReadService readService;

    public ProjectRobotCatalogValidationService(ProjectRobotCatalogAdminReadService readService) {
        this.readService = readService;
    }

    public CatalogValidationResponse validate(UUID projectId) {
        ProjectRobotCatalogAdminView view = readService.load(projectId);
        List<CatalogValidationIssueResponse> errors = new ArrayList<>();
        List<CatalogValidationIssueResponse> warnings = new ArrayList<>();

        validateProfile(view.profile(), errors, warnings);
        validateResources(view.resources(), errors, warnings);
        validateKeywords(view.keywords(), view.resources(), errors, warnings);

        return new CatalogValidationResponse(projectId, view.configurationVersion(), errors.isEmpty(),
                List.copyOf(errors), List.copyOf(warnings), UNVERIFIED);
    }

    private void validateProfile(AdminRobotProfile profile, List<CatalogValidationIssueResponse> errors,
                                 List<CatalogValidationIssueResponse> warnings) {
        if (profile == null) {
            error(errors, "PROFILE_MISSING", "profile", "Aucun profil Robot n'est configure");
            return;
        }
        if (profile.catalogVersion() == null || profile.catalogVersion().isBlank())
            error(errors, "CATALOG_VERSION_INVALID", "profile.catalogVersion", "La version du catalogue est obligatoire");
        if (!isSafeRobotName(profile.testSetupKeyword()))
            error(errors, "SETUP_INVALID", "profile.testSetupKeyword", "Le Test Setup est absent ou invalide");
        if (!isSafeRobotName(profile.testTeardownKeyword()))
            error(errors, "TEARDOWN_INVALID", "profile.testTeardownKeyword", "Le Test Teardown est absent ou invalide");
        if (!profile.catalogConfigured())
            warning(warnings, "CATALOG_NOT_CONFIGURED", "profile.catalogConfigured", "Le catalogue n'est pas active");
        if (!profile.resourcesConfigured())
            warning(warnings, "RESOURCES_NOT_CONFIGURED", "profile.resourcesConfigured", "Les ressources ne sont pas certifiees");
    }

    private void validateResources(List<AdminRobotResource> resources,
                                   List<CatalogValidationIssueResponse> errors,
                                   List<CatalogValidationIssueResponse> warnings) {
        if (resources.isEmpty()) {
            error(errors, "RESOURCE_REQUIRED", "resources", "Au moins une ressource doit etre associee au projet");
            return;
        }
        Set<UUID> ids = new HashSet<>();
        Set<Integer> orders = new HashSet<>();
        for (int index = 0; index < resources.size(); index++) {
            AdminRobotResource resource = resources.get(index);
            String path = "resources[" + index + "]";
            if (!ids.add(resource.id())) error(errors, "RESOURCE_DUPLICATE", path + ".id", "Ressource associee plusieurs fois");
            if (!resource.associated()) error(errors, "RESOURCE_ASSOCIATION_INVALID", path, "Association projet-ressource incoherente");
            if (resource.importOrder() == null || resource.importOrder() < 0 || !orders.add(resource.importOrder()))
                error(errors, "RESOURCE_ORDER_INVALID", path + ".importOrder", "Ordre de ressource invalide ou duplique");
            if (!isSafeResourcePath(resource.relativePath()))
                error(errors, "RESOURCE_PATH_INVALID", path + ".relativePath", "Chemin relatif de ressource invalide");
            if (!resource.registryActive() || !Boolean.TRUE.equals(resource.associationActive()))
                warning(warnings, "RESOURCE_INACTIVE", path + ".active", "Cette ressource associee est inactive");
            if (resource.sha256() == null)
                warning(warnings, "RESOURCE_SHA256_UNAVAILABLE", path + ".sha256", "Aucune empreinte declaree n'est disponible");
        }
    }

    private void validateKeywords(List<AdminRobotKeyword> keywords, List<AdminRobotResource> resources,
                                  List<CatalogValidationIssueResponse> errors,
                                  List<CatalogValidationIssueResponse> warnings) {
        Set<UUID> associatedResources = new HashSet<>();
        Set<UUID> activeResources = new HashSet<>();
        resources.forEach(resource -> {
            associatedResources.add(resource.id());
            if (resource.registryActive() && Boolean.TRUE.equals(resource.associationActive())) activeResources.add(resource.id());
        });
        if (keywords.stream().noneMatch(AdminRobotKeyword::active))
            error(errors, "ACTIVE_KEYWORD_REQUIRED", "keywords", "Au moins un mot-cle actif est obligatoire");

        Set<String> normalizedNames = new HashSet<>();
        Set<Integer> orders = new HashSet<>();
        for (int index = 0; index < keywords.size(); index++) {
            AdminRobotKeyword keyword = keywords.get(index);
            String path = "keywords[" + index + "]";
            List<CatalogValidationIssueResponse> target = keyword.active() ? errors : warnings;
            if (!normalizedNames.add(keyword.normalizedName()))
                issue(target, keyword.active(), "KEYWORD_NAME_DUPLICATE", path + ".normalizedName", "Nom normalise duplique");
            if (keyword.displayOrder() < 0 || !orders.add(keyword.displayOrder()))
                issue(target, keyword.active(), "KEYWORD_ORDER_INVALID", path + ".displayOrder", "Ordre invalide ou duplique");
            if (!isSafeRobotName(keyword.name()))
                issue(target, keyword.active(), "KEYWORD_NAME_INVALID", path + ".name", "Nom de mot-cle Robot invalide");
            if (!associatedResources.contains(keyword.resourceId()))
                issue(target, keyword.active(), "KEYWORD_RESOURCE_NOT_ASSOCIATED", path + ".resourceId", "Ressource non associee au projet");
            else if (keyword.active() && !activeResources.contains(keyword.resourceId()))
                error(errors, "KEYWORD_RESOURCE_INACTIVE", path + ".resourceId", "Un mot-cle actif utilise une ressource inactive");
            validateArguments(keyword, path, target);
        }
    }

    private void validateArguments(AdminRobotKeyword keyword, String keywordPath,
                                   List<CatalogValidationIssueResponse> issues) {
        Set<Integer> positions = new HashSet<>();
        Set<String> names = new HashSet<>();
        int expected = 0;
        for (int index = 0; index < keyword.arguments().size(); index++) {
            AdminRobotKeywordArgument argument = keyword.arguments().get(index);
            String path = keywordPath + ".arguments[" + index + "]";
            if (argument.position() != expected++ || !positions.add(argument.position()))
                issue(issues, keyword.active(), "ARGUMENT_POSITION_INVALID", path + ".position", "Positions non contigues ou dupliquees");
            if (argument.name() == null || argument.name().isBlank() || !names.add(argument.name()))
                issue(issues, keyword.active(), "ARGUMENT_NAME_INVALID", path + ".name", "Nom d'argument absent ou duplique");
            if (!("TEXT".equals(argument.type()) || "ROUTE".equals(argument.type())))
                issue(issues, keyword.active(), "ARGUMENT_TYPE_INVALID", path + ".type", "Type d'argument non autorise");
            if (!argument.required())
                issue(issues, keyword.active(), "OPTIONAL_ARGUMENT_UNSUPPORTED", path + ".required", "Les arguments optionnels ne sont pas supportes");
            if (argument.maxLength() < 1 || argument.maxLength() > 200)
                issue(issues, keyword.active(), "ARGUMENT_MAX_LENGTH_INVALID", path + ".maxLength", "Longueur maximale invalide");
            if ("ROUTE".equals(argument.type()) && argument.allowedValues().isEmpty())
                issue(issues, keyword.active(), "ROUTE_VALUES_REQUIRED", path + ".allowedValues", "Une route doit definir des valeurs autorisees");
            for (int valueIndex = 0; valueIndex < argument.allowedValues().size(); valueIndex++) {
                if (!isSafeCell(argument.allowedValues().get(valueIndex)))
                    issue(issues, keyword.active(), "ALLOWED_VALUE_INVALID",
                            path + ".allowedValues[" + valueIndex + "]", "Valeur autorisee dangereuse ou invalide");
            }
        }
    }

    private boolean isSafeResourcePath(String value) {
        if (value == null || value.startsWith("/") || value.contains("\\")
                || !SAFE_RESOURCE_PATH.matcher(value).matches()) return false;
        try {
            Path normalized = Path.of(value).normalize();
            return !normalized.isAbsolute() && !normalized.startsWith("..")
                    && value.equals(normalized.toString().replace('\\', '/'));
        } catch (InvalidPathException exception) {
            return false;
        }
    }

    private boolean isSafeRobotName(String value) {
        return value != null && !value.isBlank() && value.equals(value.trim()) && value.length() <= 120
                && !value.contains("  ") && value.indexOf('|') < 0
                && value.chars().noneMatch(Character::isISOControl) && !ROBOT_VARIABLE.matcher(value).find();
    }

    private boolean isSafeCell(String value) {
        return value != null && !value.isBlank() && value.equals(value.trim()) && value.length() <= 200
                && !value.contains("  ") && value.indexOf('|') < 0
                && value.chars().noneMatch(Character::isISOControl) && !ROBOT_VARIABLE.matcher(value).find();
    }

    private void error(List<CatalogValidationIssueResponse> issues, String code, String path, String message) {
        issues.add(new CatalogValidationIssueResponse("ERROR", code, path, message));
    }

    private void warning(List<CatalogValidationIssueResponse> issues, String code, String path, String message) {
        issues.add(new CatalogValidationIssueResponse("WARNING", code, path, message));
    }

    private void issue(List<CatalogValidationIssueResponse> issues, boolean active,
                       String code, String path, String message) {
        issues.add(new CatalogValidationIssueResponse(active ? "ERROR" : "WARNING", code, path, message));
    }
}
