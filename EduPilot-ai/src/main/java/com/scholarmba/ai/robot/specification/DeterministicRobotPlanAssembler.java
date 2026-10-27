package com.scholarmba.ai.robot.specification;

import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeyword;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotStep;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Builds a preview plan exclusively from an already-resolved deterministic mapping.
 * This component has no LLM, repository, Runner, publisher or generator dependency.
 */
@Component
public final class DeterministicRobotPlanAssembler {
    private final RobotCapabilityRegistry registry;
    private final RobotPlanValidator planValidator;

    public DeterministicRobotPlanAssembler(RobotCapabilityRegistry registry,
                                           RobotPlanValidator planValidator) {
        this.registry = registry;
        this.planValidator = planValidator;
    }

    public RobotPlanAssemblyResult assemble(
            BusinessTestUnderstanding understanding,
            BusinessUnderstandingValidationResult validation,
            BusinessToRobotMappingService.MappingResult mapping,
            ProjectRobotCatalogSnapshot catalog) {
        List<RobotPlanAssemblyIssue> issues = new ArrayList<>();
        if (validation == null || !validation.complete() || understanding == null) {
            issues.add(issue("UNDERSTANDING_NOT_COMPLETE", null,
                    "La compréhension métier doit être complète et sans blocage"));
            return refused(mapping, catalog, issues);
        }
        if (mapping == null || !"MAPPED".equals(mapping.status()) || !mapping.blockers().isEmpty()
                || mapping.diagnostics().stream().anyMatch(value -> value.status() != RobotStepMappingDiagnostic.Status.MAPPED)) {
            issues.add(issue("MAPPING_NOT_COMPLETE", null,
                    "Toutes les étapes métier doivent être mappées sans blocage"));
            return refused(mapping, catalog, issues);
        }
        validateContext(mapping, catalog, issues);
        validateStepIndexes(understanding, mapping, issues);
        validateAssertionAllocation(understanding, mapping, issues);
        if (!issues.isEmpty()) return refused(mapping, catalog, issues);

        List<RobotStep> robotSteps = new ArrayList<>();
        List<RobotPlanStepTrace> traces = new ArrayList<>();
        for (int robotIndex = 0; robotIndex < mapping.resolvedSteps().size(); robotIndex++) {
            BusinessToRobotMappingService.ResolvedStep resolved = mapping.resolvedSteps().get(robotIndex);
            if (BusinessToRobotMappingService.APPLICATION_OPEN_VIA_NAVIGATION_RULE.equals(resolved.ruleId())) {
                if (!isCoveredByFollowingNavigation(mapping, robotIndex, resolved)) {
                    issues.add(issue("BUSINESS_STEP_COVERAGE_INVALID", resolved.index(),
                            "La précondition d'ouverture n'est pas couverte par la navigation suivante"));
                    continue;
                }
            }
            RobotCapabilityRegistry.Binding binding = registry.binding(resolved.capabilityType()).orElse(null);
            if (binding == null || !binding.keywordName().equals(resolved.keywordName())) {
                issues.add(issue("BINDING_MISMATCH", resolved.index(),
                        "Le binding résolu ne correspond pas au registre serveur"));
                continue;
            }
            List<ProjectRobotKeyword> keywords = catalog.keywords().stream()
                    .filter(keyword -> binding.keywordName().equals(keyword.name())).toList();
            if (keywords.size() != 1) {
                issues.add(issue("BINDING_MISMATCH", resolved.index(),
                        "Le binding résolu n'est pas unique dans le snapshot du projet"));
                continue;
            }
            ProjectRobotKeyword keyword = keywords.getFirst();
            String problem = registry.validateSignature(binding, keyword);
            if (problem == null) problem = registry.validateValues(binding, keyword, resolved.data());
            if (problem != null) {
                issues.add(issue("ARGUMENT_INVALID", resolved.index(), problem));
                continue;
            }
            int planStepIndex = robotSteps.size();
            if (!BusinessToRobotMappingService.APPLICATION_OPEN_VIA_NAVIGATION_RULE.equals(resolved.ruleId()))
                robotSteps.add(new RobotStep(binding.keywordName(), resolved.data()));
            traces.add(new RobotPlanStepTrace(resolved.index(), planStepIndex, resolved.capabilityType(),
                    binding.keywordName(), resolved.ruleId(), resolved.assertionReferences()));
        }
        if (!issues.isEmpty()) return refused(mapping, catalog, issues);

        RobotPlan plan = new RobotPlan("1.0", understanding.intent(), robotSteps);
        try {
            planValidator.validate(plan, catalog);
        } catch (IllegalArgumentException exception) {
            return refused(mapping, catalog, List.of(issue("PLAN_INVALID", null, exception.getMessage())));
        }
        return new RobotPlanAssemblyResult(RobotPlanAssemblyStatus.ASSEMBLED, plan, mapping.projectId(),
                mapping.catalogVersion(), mapping.registryVersion(), mapping.mappingRulesetVersion(), traces, List.of());
    }

    /** Typed deterministic assembly path; the existing AI understanding path above is unchanged. */
    public RobotPlanAssemblyResult assemble(DeterministicScenarioDefinition definition,
                                             DeterministicRobotMapping mapping,
                                             ProjectRobotCatalogSnapshot catalog) {
        List<RobotPlanAssemblyIssue> issues = new ArrayList<>();
        UUID projectId = catalog == null ? null : catalog.projectId();
        long catalogVersion = catalog == null ? 0 : catalog.configurationVersion();
        if (definition == null || mapping == null || catalog == null) {
            issues.add(issue("DETERMINISTIC_ASSEMBLY_INPUT_MISSING", null,
                    "La définition, le mapping et le catalogue sont obligatoires"));
            return refused(projectId, catalogVersion, mapping == null ? RobotCapabilityRegistry.REGISTRY_VERSION
                    : mapping.registryVersion(), DeterministicScenarioMappingService.RULESET_VERSION, issues);
        }
        if (definition.name() == null || !definition.name().equals(mapping.scenarioName())
                || !catalog.projectId().equals(mapping.projectId()))
            issues.add(issue("DETERMINISTIC_CONTEXT_MISMATCH", null,
                    "Le nom ou le projet du mapping ne correspond pas à la définition"));
        if (catalog.configurationVersion() != mapping.catalogConfigurationVersion())
            issues.add(issue("CATALOG_VERSION_MISMATCH", null,
                    "La version du catalogue a changé depuis le mapping"));
        if (!RobotCapabilityRegistry.REGISTRY_VERSION.equals(mapping.registryVersion())
                || !DeterministicScenarioMappingService.RULESET_VERSION.equals(mapping.mappingRulesetVersion()))
            issues.add(issue("DETERMINISTIC_RULESET_MISMATCH", null,
                    "La version du registre ou du mapping a changé"));
        if (definition.steps() == null || mapping.resolvedSteps().size() != definition.steps().size()
                || mapping.traces().size() != definition.steps().size()
                || !definition.steps().equals(mapping.structuredSteps()))
            issues.add(issue("DETERMINISTIC_TRACE_INCOMPLETE", null,
                    "Le nombre de mappings ou de traces diffère du nombre d'étapes"));
        if (!issues.isEmpty()) return refused(projectId, catalogVersion, mapping.registryVersion(),
                mapping.mappingRulesetVersion(), issues);

        List<RobotStep> robotSteps = new ArrayList<>();
        for (int index = 0; index < definition.steps().size(); index++) {
            var requested = definition.steps().get(index);
            var resolved = mapping.resolvedSteps().get(index);
            var trace = mapping.traces().get(index);
            if (requested == null || requested.capability() == null) {
                issues.add(issue("DETERMINISTIC_STEP_INVALID", index, "La capacité de l'étape est absente"));
                continue;
            }
            RobotCapabilityRegistry.Binding binding = registry.binding(requested.capability()).orElse(null);
            if (resolved.index() != index || resolved.capabilityType() != requested.capability()
                    || binding == null || !binding.keywordName().equals(resolved.keywordName())
                    || !binding.mappingRuleId().equals(resolved.ruleId())
                    || trace.businessStepIndex() != index || trace.robotStepIndex() != index
                    || trace.capabilityType() != requested.capability()
                    || !resolved.keywordName().equals(trace.keywordName())
                    || !resolved.ruleId().equals(trace.ruleId())) {
                issues.add(issue("DETERMINISTIC_TRACE_INVALID", index,
                        "La trace ne correspond pas à l'étape structurée"));
                continue;
            }
            if (requested.parameters() == null
                    || !requested.parameters().keySet().equals(binding.arguments().stream()
                        .map(RobotCapabilityRegistry.ExpectedArgument::inputName).collect(java.util.stream.Collectors.toSet()))
                    || !resolved.data().equals(binding.arguments().stream()
                        .map(argument -> requested.parameters().get(argument.inputName())).toList())) {
                issues.add(issue("DETERMINISTIC_MAPPING_INPUT_MISMATCH", index,
                        "Les arguments résolus ne correspondent pas à l'entrée structurée"));
                continue;
            }
            List<BusinessAssertionReference> expectedReferences =
                    requested.capability() == BusinessCapabilityType.PAGE_TITLE_VERIFICATION
                            || requested.capability() == BusinessCapabilityType.SHELL_VERIFICATION
                            ? List.of(new BusinessAssertionReference(AssertionScope.STEP, index)) : List.of();
            if (!expectedReferences.equals(resolved.assertionReferences())
                    || !expectedReferences.equals(trace.assertionReferences())) {
                issues.add(issue("DETERMINISTIC_TRACE_INVALID", index,
                        "Les références d'assertion ne correspondent pas à l'étape"));
                continue;
            }
            List<com.scholarmba.ai.robot.catalog.project.ProjectRobotKeyword> keywords = catalog.keywords().stream()
                    .filter(keyword -> binding.keywordName().equals(keyword.name())).toList();
            if (keywords.size() != 1) {
                issues.add(issue("BINDING_MISMATCH", index,
                        "Le binding serveur n'est pas unique dans le catalogue du projet"));
                continue;
            }
            var keyword = keywords.getFirst();
            String problem = registry.validateSignature(binding, keyword);
            if (problem == null) problem = registry.validateValues(binding, keyword, resolved.data());
            if (problem != null) {
                issues.add(issue("ARGUMENT_INVALID", index, problem));
                continue;
            }
            robotSteps.add(new RobotStep(binding.keywordName(), resolved.data()));
        }
        if (issues.isEmpty() && definition.steps().stream().noneMatch(step -> step != null
                && (step.capability() == BusinessCapabilityType.PAGE_TITLE_VERIFICATION
                    || step.capability() == BusinessCapabilityType.SHELL_VERIFICATION)))
            issues.add(issue("VERIFICATION_STEP_REQUIRED", null,
                    "Au moins une étape de vérification est obligatoire"));
        if (!issues.isEmpty()) return refused(projectId, catalogVersion, mapping.registryVersion(),
                mapping.mappingRulesetVersion(), issues);

        RobotPlan plan = new RobotPlan("1.0", definition.name(), robotSteps);
        try {
            planValidator.validate(plan, catalog);
        } catch (IllegalArgumentException exception) {
            return refused(projectId, catalogVersion, mapping.registryVersion(), mapping.mappingRulesetVersion(),
                    List.of(issue("PLAN_INVALID", null, "Le plan Robot déterministe est invalide")));
        }
        return new RobotPlanAssemblyResult(RobotPlanAssemblyStatus.ASSEMBLED, plan, projectId, catalogVersion,
                mapping.registryVersion(), mapping.mappingRulesetVersion(), mapping.traces(), List.of());
    }

    private static boolean isCoveredByFollowingNavigation(
            BusinessToRobotMappingService.MappingResult mapping, int position,
            BusinessToRobotMappingService.ResolvedStep opening) {
        if (position + 1 >= mapping.resolvedSteps().size()) return false;
        BusinessToRobotMappingService.ResolvedStep navigation = mapping.resolvedSteps().get(position + 1);
        return navigation.index() == opening.index() + 1
                && navigation.capabilityType() == BusinessCapabilityType.NAVIGATION
                && "SEMANTIC_NAVIGATION_V2".equals(navigation.ruleId())
                && opening.keywordName().equals(navigation.keywordName())
                && opening.data().equals(navigation.data());
    }

    private static void validateContext(BusinessToRobotMappingService.MappingResult mapping,
                                        ProjectRobotCatalogSnapshot catalog,
                                        List<RobotPlanAssemblyIssue> issues) {
        if (catalog == null) {
            issues.add(issue("CATALOG_MISSING", null, "Le snapshot du catalogue est absent"));
            return;
        }
        if (!catalog.projectId().equals(mapping.projectId()))
            issues.add(issue("PROJECT_MISMATCH", null,
                    "Le mapping et le catalogue n'appartiennent pas au même projet"));
        if (catalog.configurationVersion() != mapping.catalogVersion())
            issues.add(issue("CATALOG_VERSION_MISMATCH", null,
                    "La version du catalogue a changé depuis le mapping"));
        if (!RobotCapabilityRegistry.REGISTRY_VERSION.equals(mapping.registryVersion()))
            issues.add(issue("REGISTRY_VERSION_MISMATCH", null,
                    "La version du registre a changé depuis le mapping"));
        if (!BusinessToRobotMappingService.RULESET_VERSION.equals(mapping.mappingRulesetVersion()))
            issues.add(issue("MAPPING_RULESET_VERSION_MISMATCH", null,
                    "La version des règles de mapping a changé"));
        if (mapping.sourceCatalog() != catalog)
            issues.add(issue("CATALOG_SNAPSHOT_MISMATCH", null,
                    "Le snapshot utilisé pour l'assemblage n'est pas l'instance utilisée pour le mapping"));
    }

    private static void validateStepIndexes(BusinessTestUnderstanding understanding,
                                            BusinessToRobotMappingService.MappingResult mapping,
                                            List<RobotPlanAssemblyIssue> issues) {
        if (mapping.resolvedSteps().size() != understanding.steps().size())
            issues.add(issue("STEP_MAPPING_MISSING", null,
                    "Le nombre d'étapes résolues diffère du nombre d'étapes métier"));
        Set<Integer> indexes = new HashSet<>();
        for (int position = 0; position < mapping.resolvedSteps().size(); position++) {
            var resolved = mapping.resolvedSteps().get(position);
            if (!indexes.add(resolved.index()))
                issues.add(issue("STEP_MAPPING_DUPLICATE", resolved.index(),
                        "Plusieurs instructions ciblent la même étape métier"));
            if (resolved.index() < 0 || resolved.index() >= understanding.steps().size())
                issues.add(issue("STEP_MAPPING_MISSING", resolved.index(), "Index d'étape métier hors limites"));
            else if (resolved.index() != position)
                issues.add(issue("STEP_MAPPING_ORDER_INVALID", resolved.index(),
                        "L'ordre du mapping ne correspond pas à l'ordre métier"));
            if (resolved.capabilityType() == null || resolved.ruleId() == null || resolved.ruleId().isBlank())
                issues.add(issue("MAPPING_PROVENANCE_MISSING", resolved.index(),
                        "La provenance déterministe du mapping est incomplète"));
        }
    }

    private static void validateAssertionAllocation(BusinessTestUnderstanding understanding,
                                                    BusinessToRobotMappingService.MappingResult mapping,
                                                    List<RobotPlanAssemblyIssue> issues) {
        for (var resolved : mapping.resolvedSteps()) for (BusinessAssertionReference reference : resolved.assertionReferences()) {
            boolean valid = reference.scope() == AssertionScope.STEP
                    ? reference.index() < understanding.steps().size() && reference.index() == resolved.index()
                    : reference.index() < understanding.assertions().size();
            if (!valid) issues.add(issue("ASSERTION_REFERENCE_INVALID", resolved.index(),
                    "Une référence d'assertion du mapping est invalide"));
        }
        for (BusinessAssertionReference reference : mapping.unassignedAssertionReferences())
            issues.add(new RobotPlanAssemblyIssue("ASSERTION_UNATTRIBUTED", stepIndex(reference), reference,
                    "Une assertion exécutable n'est attribuée à aucune instruction Robot"));
        for (BusinessAssertionReference reference : mapping.ambiguousAssertionReferences())
            issues.add(new RobotPlanAssemblyIssue("ASSERTION_AMBIGUOUS", stepIndex(reference), reference,
                    "Une assertion exécutable est attribuée à plusieurs instructions Robot"));
    }

    private static Integer stepIndex(BusinessAssertionReference reference) {
        return reference.scope() == AssertionScope.STEP ? reference.index() : null;
    }

    private static RobotPlanAssemblyResult refused(BusinessToRobotMappingService.MappingResult mapping,
                                                   ProjectRobotCatalogSnapshot catalog,
                                                   List<RobotPlanAssemblyIssue> issues) {
        return RobotPlanAssemblyResult.refused(
                mapping == null ? catalog == null ? null : catalog.projectId() : mapping.projectId(),
                mapping == null ? catalog == null ? 0 : catalog.configurationVersion() : mapping.catalogVersion(),
                mapping == null ? RobotCapabilityRegistry.REGISTRY_VERSION : mapping.registryVersion(),
                mapping == null ? BusinessToRobotMappingService.RULESET_VERSION : mapping.mappingRulesetVersion(),
                issues);
    }

    private static RobotPlanAssemblyResult refused(UUID projectId, long catalogVersion, String registryVersion,
                                                   String rulesetVersion, List<RobotPlanAssemblyIssue> issues) {
        return RobotPlanAssemblyResult.refused(projectId, catalogVersion, registryVersion, rulesetVersion, issues);
    }

    private static RobotPlanAssemblyIssue issue(String code, Integer businessStepIndex, String message) {
        return new RobotPlanAssemblyIssue(code, businessStepIndex, message);
    }
}
