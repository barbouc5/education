package com.scholarmba.ai.robot.specification;

import com.scholarmba.ai.project.security.CurrentActorProvider;
import com.scholarmba.ai.project.security.ProjectAuthorizationService;
import com.scholarmba.ai.robot.catalog.project.DesignCatalogService;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeyword;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotStep;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.CREATE_DRAFT;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.PROJECT_ACCESS;

/** Project-scoped discovery of closed-registry capabilities supported by the current eligible catalog. */
@Service
public class DeterministicCapabilityDiscoveryService {
    private final CurrentActorProvider actors;
    private final ProjectAuthorizationService permissions;
    private final DesignCatalogService catalogs;
    private final RobotCapabilityRegistry registry;
    private final RobotPlanValidator planValidator;

    public DeterministicCapabilityDiscoveryService(CurrentActorProvider actors,
            ProjectAuthorizationService permissions, DesignCatalogService catalogs,
            RobotCapabilityRegistry registry, RobotPlanValidator planValidator) {
        this.actors = actors;
        this.permissions = permissions;
        this.catalogs = catalogs;
        this.registry = registry;
        this.planValidator = planValidator;
    }

    public CapabilitiesResponse available(UUID projectId) {
        var actor = actors.currentActor();
        permissions.require(actor, projectId, PROJECT_ACCESS);
        permissions.require(actor, projectId, CREATE_DRAFT);
        ProjectRobotCatalogSnapshot catalog = catalogs.loadRequiredForDesign(projectId);

        List<CapabilityOption> available = new ArrayList<>();
        for (RobotCapabilityRegistry.Binding binding : registry.supportedBindings()) {
            List<ProjectRobotKeyword> matches = catalog.keywords().stream()
                    .filter(keyword -> binding.keywordName().equals(keyword.name())).toList();
            if (matches.size() != 1) continue;
            ProjectRobotKeyword keyword = matches.getFirst();
            if (registry.validateSignature(binding, keyword) != null) continue;

            List<ParameterOption> parameters = new ArrayList<>();
            boolean compatible = true;
            for (int index = 0; index < binding.arguments().size(); index++) {
                RobotCapabilityRegistry.ExpectedArgument expected = binding.arguments().get(index);
                var actual = keyword.arguments().get(index);
                List<String> allowedValues = expected.valuePolicy() == RobotCapabilityRegistry.ValuePolicy.CATALOG_ALLOWED_VALUE
                        ? usableRoutes(binding, keyword, actual.allowedValues(), catalog) : List.of();
                if (expected.valuePolicy() == RobotCapabilityRegistry.ValuePolicy.CATALOG_ALLOWED_VALUE
                        && allowedValues.isEmpty()) compatible = false;
                parameters.add(new ParameterOption(expected.inputName(), label(expected.inputName()), expected.type(),
                        expected.required(), expected.maxLength(), allowedValues));
            }
            if (compatible) available.add(new CapabilityOption(binding.type(), binding.label(), binding.description(), parameters));
        }
        return new CapabilitiesResponse(projectId, catalog.configurationVersion(),
                RobotCapabilityRegistry.REGISTRY_VERSION, available);
    }

    private List<String> usableRoutes(RobotCapabilityRegistry.Binding binding, ProjectRobotKeyword keyword,
                                      List<String> routes, ProjectRobotCatalogSnapshot catalog) {
        List<String> valid = new ArrayList<>();
        for (String route : routes) {
            if (registry.validateValues(binding, keyword, List.of(route)) != null) continue;
            try {
                planValidator.validate(new RobotPlan("1.0", "Route autorisee", List.of(
                        new RobotStep(keyword.name(), List.of(route)))),
                        catalog);
                valid.add(route);
            } catch (IllegalArgumentException ignored) {
                // Do not advertise a catalog value the plan validator itself would reject.
            }
        }
        return List.copyOf(valid);
    }

    private static String label(String parameter) {
        return switch (parameter) {
            case "route" -> "Page";
            case "expectedTitle" -> "Titre attendu";
            default -> parameter;
        };
    }

    public record CapabilitiesResponse(UUID projectId, long catalogConfigurationVersion,
            String registryVersion, List<CapabilityOption> capabilities) {
        public CapabilitiesResponse { capabilities = List.copyOf(capabilities); }
    }
    public record CapabilityOption(BusinessCapabilityType id, String label, String description,
            List<ParameterOption> parameters) {
        public CapabilityOption { parameters = List.copyOf(parameters); }
    }
    public record ParameterOption(String id, String label, String type, boolean required,
            int maxLength, List<String> allowedValues) {
        public ParameterOption { allowedValues = List.copyOf(allowedValues); }
    }
}
