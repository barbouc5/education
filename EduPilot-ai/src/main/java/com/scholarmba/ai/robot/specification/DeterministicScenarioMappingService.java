package com.scholarmba.ai.robot.specification;

import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeyword;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotStep;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Resolves structured business capability IDs without natural-language interpretation. */
@Component
public final class DeterministicScenarioMappingService {
    public static final String RULESET_VERSION = "STRUCTURED_CAPABILITY_MAPPING_V1";
    private static final Set<BusinessCapabilityType> VERIFICATION_CAPABILITIES = Set.of(
            BusinessCapabilityType.PAGE_TITLE_VERIFICATION, BusinessCapabilityType.SHELL_VERIFICATION);

    private final RobotCapabilityRegistry registry;
    private final RobotPlanValidator planValidator;

    public DeterministicScenarioMappingService(RobotCapabilityRegistry registry, RobotPlanValidator planValidator) {
        this.registry = registry;
        this.planValidator = planValidator;
    }

    public DeterministicRobotMapping map(DeterministicScenarioDefinition definition,
                                        ProjectRobotCatalogSnapshot catalog) {
        if (definition == null || definition.name() == null || definition.name().isBlank()
                || definition.name().length() > 120) {
            throw failure("SCENARIO_NAME_INVALID", null, "name");
        }
        if (catalog == null) throw failure("PROJECT_CATALOG_REQUIRED", null, null);
        List<DeterministicScenarioDefinition.Step> steps = definition.steps();
        if (steps == null || steps.isEmpty()) throw failure("STEP_COUNT_INVALID", null, "steps");
        if (steps.size() > 25) throw failure("STEP_COUNT_INVALID", null, "steps");
        if (steps.stream().noneMatch(step -> step != null && VERIFICATION_CAPABILITIES.contains(step.capability())))
            throw failure("VERIFICATION_STEP_REQUIRED", null, "steps");

        List<BusinessToRobotMappingService.ResolvedStep> resolved = new ArrayList<>(steps.size());
        List<RobotPlanStepTrace> traces = new ArrayList<>(steps.size());
        List<RobotStep> robotSteps = new ArrayList<>(steps.size());
        for (int index = 0; index < steps.size(); index++) {
            DeterministicScenarioDefinition.Step step = steps.get(index);
            if (step == null || step.capability() == null || step.capability() == BusinessCapabilityType.UNSUPPORTED)
                throw failure("CAPABILITY_UNSUPPORTED", index, "capability");

            RobotCapabilityRegistry.Binding binding = registry.binding(step.capability()).orElse(null);
            if (binding == null) throw failure("CAPABILITY_UNSUPPORTED", index, "capability");
            List<ProjectRobotKeyword> matches = catalog.keywords().stream()
                    .filter(keyword -> binding.keywordName().equals(keyword.name())).toList();
            if (matches.isEmpty()) throw failure("CAPABILITY_NOT_AVAILABLE", index, "capability");
            if (matches.size() != 1) throw failure("CAPABILITY_BINDING_AMBIGUOUS", index, "capability");
            ProjectRobotKeyword keyword = matches.getFirst();
            if (registry.validateSignature(binding, keyword) != null)
                throw failure("CAPABILITY_SIGNATURE_INVALID", index, "capability");

            Map<String, String> parameters = step.parameters();
            if (parameters == null) throw failure("PARAMETERS_REQUIRED", index, "parameters");
            Set<String> expectedNames = binding.arguments().stream()
                    .map(RobotCapabilityRegistry.ExpectedArgument::inputName).collect(Collectors.toUnmodifiableSet());
            for (String supplied : parameters.keySet()) {
                if (!expectedNames.contains(supplied)) throw failure("PARAMETER_UNKNOWN", index, supplied);
            }

            List<String> values = new ArrayList<>(binding.arguments().size());
            for (RobotCapabilityRegistry.ExpectedArgument argument : binding.arguments()) {
                String value = parameters.get(argument.inputName());
                if (argument.required() && (value == null || value.isBlank()))
                    throw failure("PARAMETER_REQUIRED", index, argument.inputName());
                if (value == null) throw failure("PARAMETER_REQUIRED", index, argument.inputName());
                values.add(value);
            }
            if (registry.validateValues(binding, keyword, values) != null)
                throw failure("PARAMETER_INVALID", index,
                        binding.arguments().isEmpty() ? "parameters" : binding.arguments().getFirst().inputName());

            List<BusinessAssertionReference> assertionReferences = VERIFICATION_CAPABILITIES.contains(step.capability())
                    ? List.of(new BusinessAssertionReference(AssertionScope.STEP, index)) : List.of();
            RobotStep robotStep = new RobotStep(keyword.name(), values);
            try {
                planValidator.validate(new RobotPlan("1.0", "Etape déterministe", List.of(robotStep)), catalog);
            } catch (IllegalArgumentException invalidArgument) {
                String parameter = binding.arguments().isEmpty() ? "parameters"
                        : binding.arguments().getFirst().inputName();
                throw failure("PARAMETER_INVALID", index, parameter);
            }
            resolved.add(new BusinessToRobotMappingService.ResolvedStep(index, step.capability(), keyword.name(),
                    values, binding.mappingRuleId(), assertionReferences));
            traces.add(new RobotPlanStepTrace(index, index, step.capability(), keyword.name(),
                    binding.mappingRuleId(), assertionReferences));
            robotSteps.add(robotStep);
        }

        try {
            planValidator.validate(new RobotPlan("1.0", definition.name(), robotSteps), catalog);
        } catch (IllegalArgumentException invalidPlan) {
            throw failure("ROBOT_PLAN_INVALID", null, null);
        }
        UUID projectId = catalog.projectId();
        if (projectId == null) throw failure("PROJECT_CATALOG_INVALID", null, null);
        return new DeterministicRobotMapping(definition.name(), projectId, catalog.configurationVersion(),
                RobotCapabilityRegistry.REGISTRY_VERSION, RULESET_VERSION, steps, resolved, traces);
    }

    private static DeterministicMappingException failure(String code, Integer index, String parameter) {
        return new DeterministicMappingException(code, index, parameter);
    }
}
