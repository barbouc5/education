package com.scholarmba.ai.robot.specification;

import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeyword;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeywordArgument;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeterministicScenarioMappingServiceTest {
    private final DeterministicScenarioMappingService mapper = new DeterministicScenarioMappingService(
            new RobotCapabilityRegistry(), new RobotPlanValidator());
    private final ProjectRobotCatalogSnapshot catalog = RobotTestFixtures.catalogSnapshot();

    @Test void mapsAllSupportedCapabilitiesInInputOrder() {
        var result = mapper.map(definition(
                step(BusinessCapabilityType.NAVIGATION, "route", "/eleves"),
                step(BusinessCapabilityType.PAGE_TITLE_VERIFICATION, "expectedTitle", "Élèves"),
                new DeterministicScenarioDefinition.Step(BusinessCapabilityType.SHELL_VERIFICATION, Map.of())), catalog);

        assertThat(result.resolvedSteps()).extracting(BusinessToRobotMappingService.ResolvedStep::keywordName)
                .containsExactly("Aller a la page EduPilot", "Verifier le titre de page", "Verifier le shell EduPilot");
        assertThat(result.resolvedSteps()).extracting(BusinessToRobotMappingService.ResolvedStep::index)
                .containsExactly(0, 1, 2);
        assertThat(result.traces()).extracting(RobotPlanStepTrace::robotStepIndex).containsExactly(0, 1, 2);
        assertThat(result.projectId()).isEqualTo(catalog.projectId());
        assertThat(result.catalogConfigurationVersion()).isEqualTo(catalog.configurationVersion());
    }

    @Test void mapsSuccessfullyWithoutAnOllamaClient() {
        var result = mapper.map(definition(step(BusinessCapabilityType.NAVIGATION, "route", "/eleves"),
                step(BusinessCapabilityType.PAGE_TITLE_VERIFICATION, "expectedTitle", "Élèves")), catalog);
        assertThat(result.resolvedSteps()).hasSize(2);
    }

    @Test void acceptsCustomRouteWhenProjectCatalogAllowsIt() {
        ProjectRobotCatalogSnapshot custom = withRoute(catalog, "/commandes");
        var definition = definition(step(BusinessCapabilityType.NAVIGATION, "route", "/commandes"),
                new DeterministicScenarioDefinition.Step(BusinessCapabilityType.SHELL_VERIFICATION, Map.of()));
        var result = mapper.map(definition, custom);
        assertThat(result.resolvedSteps().getFirst().data()).containsExactly("/commandes");
        var assembly = new DeterministicRobotPlanAssembler(new RobotCapabilityRegistry(), new RobotPlanValidator())
                .assemble(definition, result, custom);
        assertThat(assembly.status()).isEqualTo(RobotPlanAssemblyStatus.ASSEMBLED);
        assertThat(assembly.plan().steps().getFirst().arguments()).containsExactly("/commandes");
    }

    @Test void rejectsRouteNotInProjectAllowList() {
        assertCode("PARAMETER_INVALID", definition(step(BusinessCapabilityType.NAVIGATION, "route", "/commandes"),
                new DeterministicScenarioDefinition.Step(BusinessCapabilityType.SHELL_VERIFICATION, Map.of())), catalog);
    }

    @Test void rejectsMissingCapabilityAndIncompatibleSignature() {
        ProjectRobotCatalogSnapshot withoutShell = withKeywords(catalog, catalog.keywords().stream()
                .filter(keyword -> !keyword.name().equals("Verifier le shell EduPilot")).toList());
        assertCode("CAPABILITY_NOT_AVAILABLE", definition(step(BusinessCapabilityType.SHELL_VERIFICATION),
                step(BusinessCapabilityType.PAGE_TITLE_VERIFICATION, "expectedTitle", "Élèves")), withoutShell);

        ProjectRobotCatalogSnapshot badSignature = withKeywords(catalog, catalog.keywords().stream().map(keyword ->
                keyword.name().equals("Verifier le titre de page")
                        ? new ProjectRobotKeyword(keyword.id(), keyword.resourceId(), keyword.name(), keyword.normalizedName(),
                            keyword.businessDescription(), keyword.displayOrder(), List.of(new ProjectRobotKeywordArgument(
                            UUID.randomUUID(), 0, "label", "TEXT", 120, true, List.of()))) : keyword).toList());
        assertCode("CAPABILITY_SIGNATURE_INVALID", definition(step(BusinessCapabilityType.PAGE_TITLE_VERIFICATION,
                "expectedTitle", "Élèves"), step(BusinessCapabilityType.SHELL_VERIFICATION)), badSignature);
    }

    @Test void rejectsUnsupportedUnknownAndExtraParameters() {
        assertCode("CAPABILITY_UNSUPPORTED", definition(step(BusinessCapabilityType.UNSUPPORTED),
                step(BusinessCapabilityType.SHELL_VERIFICATION)), catalog);
        assertCode("PARAMETER_UNKNOWN", definition(new DeterministicScenarioDefinition.Step(
                BusinessCapabilityType.SHELL_VERIFICATION, Map.of("keyword", "anything")),
                step(BusinessCapabilityType.PAGE_TITLE_VERIFICATION, "expectedTitle", "Élèves")), catalog);
    }

    @Test void rejectsMissingParametersAndUnsafeOrOversizedText() {
        assertCode("PARAMETER_REQUIRED", definition(new DeterministicScenarioDefinition.Step(
                BusinessCapabilityType.NAVIGATION, Map.of()), step(BusinessCapabilityType.SHELL_VERIFICATION)), catalog);
        assertCode("PARAMETER_INVALID", definition(step(BusinessCapabilityType.PAGE_TITLE_VERIFICATION,
                "expectedTitle", "Titre\nInjected"), step(BusinessCapabilityType.SHELL_VERIFICATION)), catalog);
        assertCode("PARAMETER_INVALID", definition(step(BusinessCapabilityType.PAGE_TITLE_VERIFICATION,
                "expectedTitle", "T".repeat(121)), step(BusinessCapabilityType.SHELL_VERIFICATION)), catalog);
        assertCode("PARAMETER_INVALID", definition(step(BusinessCapabilityType.NAVIGATION,
                "route", "/" + "r".repeat(32)), step(BusinessCapabilityType.SHELL_VERIFICATION)), catalog);
    }

    @Test void enforcesStepCountVerificationAndScenarioNameRules() {
        assertCode("STEP_COUNT_INVALID", new DeterministicScenarioDefinition("Scénario", List.of()), catalog);
        List<DeterministicScenarioDefinition.Step> tooMany = new ArrayList<>();
        for (int i = 0; i < 26; i++) tooMany.add(new DeterministicScenarioDefinition.Step(
                BusinessCapabilityType.SHELL_VERIFICATION, Map.of()));
        assertCode("STEP_COUNT_INVALID", new DeterministicScenarioDefinition("Scénario", tooMany), catalog);
        assertCode("VERIFICATION_STEP_REQUIRED", definition(step(BusinessCapabilityType.NAVIGATION,
                "route", "/eleves")), catalog);
        assertCode("SCENARIO_NAME_INVALID", new DeterministicScenarioDefinition("N".repeat(121),
                List.of(step(BusinessCapabilityType.SHELL_VERIFICATION))), catalog);

        List<DeterministicScenarioDefinition.Step> atLimit = new ArrayList<>();
        for (int i = 0; i < 25; i++) atLimit.add(step(BusinessCapabilityType.SHELL_VERIFICATION));
        assertThat(mapper.map(new DeterministicScenarioDefinition("Scénario", atLimit), catalog)
                .resolvedSteps()).hasSize(25);
    }

    @Test void rejectsNullParameterValuesAsInvalid() {
        assertCode("PARAMETER_REQUIRED", definition(new DeterministicScenarioDefinition.Step(
                BusinessCapabilityType.PAGE_TITLE_VERIFICATION,
                java.util.Collections.singletonMap("expectedTitle", null)),
                step(BusinessCapabilityType.SHELL_VERIFICATION)), catalog);
    }

    private void assertCode(String code, DeterministicScenarioDefinition definition, ProjectRobotCatalogSnapshot source) {
        assertThatThrownBy(() -> mapper.map(definition, source))
                .isInstanceOf(DeterministicMappingException.class)
                .extracting(error -> ((DeterministicMappingException) error).code()).isEqualTo(code);
    }

    private static DeterministicScenarioDefinition definition(DeterministicScenarioDefinition.Step... steps) {
        return new DeterministicScenarioDefinition("Vérifier le parcours", List.of(steps));
    }

    private static DeterministicScenarioDefinition.Step step(BusinessCapabilityType capability, String key, String value) {
        return new DeterministicScenarioDefinition.Step(capability, Map.of(key, value));
    }

    private static DeterministicScenarioDefinition.Step step(BusinessCapabilityType capability) {
        return new DeterministicScenarioDefinition.Step(capability, Map.of());
    }

    private static ProjectRobotCatalogSnapshot withRoute(ProjectRobotCatalogSnapshot source, String route) {
        List<ProjectRobotKeyword> values = source.keywords().stream().map(keyword -> {
            if (!keyword.name().equals("Aller a la page EduPilot")) return keyword;
            var old = keyword.arguments().getFirst();
            var argument = new ProjectRobotKeywordArgument(old.id(), old.position(), old.name(), old.type(),
                    old.maxLength(), old.required(), List.of(route));
            return new ProjectRobotKeyword(keyword.id(), keyword.resourceId(), keyword.name(), keyword.normalizedName(),
                    keyword.businessDescription(), keyword.displayOrder(), List.of(argument));
        }).toList();
        return withKeywords(source, values);
    }

    private static ProjectRobotCatalogSnapshot withKeywords(ProjectRobotCatalogSnapshot source,
                                                               List<ProjectRobotKeyword> keywords) {
        return new ProjectRobotCatalogSnapshot(source.projectId(), source.configurationVersion(), source.profile(),
                source.resources(), keywords);
    }
}
