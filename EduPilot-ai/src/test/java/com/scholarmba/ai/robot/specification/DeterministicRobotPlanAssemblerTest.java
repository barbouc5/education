package com.scholarmba.ai.robot.specification;

import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotProfile;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import java.lang.reflect.Field;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DeterministicRobotPlanAssemblerTest {
    private final RobotCapabilityRegistry registry = new RobotCapabilityRegistry();
    private final BusinessToRobotMappingService mapper = new BusinessToRobotMappingService(registry);
    private final DeterministicRobotPlanAssembler assembler =
            new DeterministicRobotPlanAssembler(registry, new RobotPlanValidator());

    @Test void assemblesNavigationWithCompleteVersionedTrace() {
        ProjectRobotCatalogSnapshot catalog = RobotTestFixtures.catalogSnapshot();
        BusinessTestUnderstanding understanding = understanding("Consulter les élèves",
                List.of(step("Ouvrir les élèves", List.of(), "La page est visible")),
                List.of("La page est visible"));
        var result = assemble(understanding, mapper.map(understanding, catalog), catalog);

        assertThat(result.status()).isEqualTo(RobotPlanAssemblyStatus.ASSEMBLED);
        assertThat(result.plan().schemaVersion()).isEqualTo("1.0");
        assertThat(result.plan().name()).isEqualTo("Consulter les élèves");
        assertThat(result.plan().steps()).singleElement().satisfies(robotStep -> {
            assertThat(robotStep.keyword()).isEqualTo("Aller a la page EduPilot");
            assertThat(robotStep.arguments()).containsExactly("/eleves");
        });
        assertThat(result.projectId()).isEqualTo(catalog.projectId());
        assertThat(result.catalogConfigurationVersion()).isEqualTo(catalog.configurationVersion());
        assertThat(result.registryVersion()).isEqualTo(RobotCapabilityRegistry.REGISTRY_VERSION);
        assertThat(result.mappingRulesetVersion()).isEqualTo(BusinessToRobotMappingService.RULESET_VERSION);
        assertThat(result.traces()).singleElement().satisfies(trace -> {
            assertThat(trace.businessStepIndex()).isZero();
            assertThat(trace.robotStepIndex()).isZero();
            assertThat(trace.capabilityType()).isEqualTo(BusinessCapabilityType.NAVIGATION);
            assertThat(trace.ruleId()).isEqualTo("SEMANTIC_NAVIGATION_V2");
        });
    }

    @Test void preservesMultipleBusinessStepsInStrictOrder() {
        ProjectRobotCatalogSnapshot catalog = RobotTestFixtures.catalogSnapshot();
        BusinessTestUnderstanding understanding = understanding("Ouvrir les élèves et contrôler le titre",
                List.of(
                        step("Ouvrir les élèves", List.of(), "La page est visible"),
                        step("Vérifier le titre", List.of(), "Le titre Gestion des élèves est visible")),
                List.of("Le titre Gestion des élèves est visible"));

        var result = assemble(understanding, mapper.map(understanding, catalog), catalog);

        assertThat(result.status()).isEqualTo(RobotPlanAssemblyStatus.ASSEMBLED);
        assertThat(result.plan().steps()).extracting(value -> value.keyword())
                .containsExactly("Aller a la page EduPilot", "Verifier le titre de page");
        assertThat(result.plan().steps().get(1).arguments()).containsExactly("Gestion des élèves");
        assertThat(result.traces()).extracting(RobotPlanStepTrace::businessStepIndex).containsExactly(0, 1);
        assertThat(result.traces()).extracting(RobotPlanStepTrace::robotStepIndex).containsExactly(0, 1);
    }

    @Test void assemblesApplicationOpenNavigationAndShellWithExplicitCoverageAndNoDuplicateRobotAction() {
        ProjectRobotCatalogSnapshot catalog = RobotTestFixtures.catalogSnapshot();
        String shellAssertion = "Vérifier que l'interface EduPilot est correctement affichée";
        BusinessTestUnderstanding understanding = understanding("Ouvrir l'application EduPilot puis consulter les élèves",
                List.of(
                        step("Ouvrir l'application EduPilot", List.of(), ""),
                        step("Accéder à la page des élèves", List.of(), ""),
                        step(shellAssertion, List.of(), shellAssertion)),
                List.of(shellAssertion));
        var mapping = mapper.map(understanding, catalog);

        assertThat(mapping.status()).isEqualTo("MAPPED");
        var result = assemble(understanding, mapping, catalog);

        assertThat(result.status()).isEqualTo(RobotPlanAssemblyStatus.ASSEMBLED);
        assertThat(result.plan().steps()).extracting(value -> value.keyword())
                .containsExactly("Aller a la page EduPilot", "Verifier le shell EduPilot");
        assertThat(result.plan().steps().getFirst().arguments()).containsExactly("/eleves");
        assertThat(result.traces()).extracting(RobotPlanStepTrace::businessStepIndex).containsExactly(0, 1, 2);
        assertThat(result.traces()).extracting(RobotPlanStepTrace::robotStepIndex).containsExactly(0, 0, 1);
        assertThat(result.traces()).extracting(RobotPlanStepTrace::ruleId).containsExactly(
                "SEMANTIC_APP_OPEN_VIA_NAVIGATION_V1", "SEMANTIC_NAVIGATION_V2", "SEMANTIC_SHELL_V2");
    }

    @Test void refusesAssemblyWhenApplicationOpenCannotBeCoveredByFollowingActiveNavigation() {
        ProjectRobotCatalogSnapshot catalog = RobotTestFixtures.catalogSnapshot();
        BusinessTestUnderstanding understanding = understanding("Ouvrir l'application EduPilot",
                List.of(step("Ouvrir l'application EduPilot", List.of(), "")), List.of());

        assertRefused(assemble(understanding, mapper.map(understanding, catalog), catalog), "MAPPING_NOT_COMPLETE");
    }

    @Test void tracesLocalAndGlobalAssertionsAtMappingTime() {
        ProjectRobotCatalogSnapshot catalog = RobotTestFixtures.catalogSnapshot();
        String assertion = "Le titre Gestion des élèves est visible";
        BusinessTestUnderstanding understanding = understanding("Contrôler le titre",
                List.of(step("Vérifier le titre", List.of(), assertion)), List.of(assertion));
        var mapping = mapper.map(understanding, catalog);

        assertThat(mapping.resolvedSteps().getFirst().assertionReferences()).containsExactly(
                new BusinessAssertionReference(AssertionScope.STEP, 0),
                new BusinessAssertionReference(AssertionScope.GLOBAL, 0));

        var result = assemble(understanding, mapping, catalog);
        assertThat(result.status()).isEqualTo(RobotPlanAssemblyStatus.ASSEMBLED);
        assertThat(result.traces().getFirst().assertionReferences())
                .containsExactlyElementsOf(mapping.resolvedSteps().getFirst().assertionReferences());
    }

    @Test void refusesIncompleteUnderstandingAndMappingWithoutPartialPlan() {
        ProjectRobotCatalogSnapshot catalog = RobotTestFixtures.catalogSnapshot();
        BusinessTestUnderstanding understanding = understanding("Action incomplète",
                List.of(step("Rechercher Bernard", List.of("Bernard"), "Le résultat est visible")),
                List.of("Le résultat est visible"));
        var incompleteValidation = new BusinessUnderstandingValidationResult("INCOMPLETE", List.of(), List.of());

        var understandingRefusal = assembler.assemble(understanding, incompleteValidation,
                mapper.map(understanding, catalog, "INCOMPLETE"), catalog);
        assertRefused(understandingRefusal, "UNDERSTANDING_NOT_COMPLETE");

        var mappingRefusal = assemble(understanding, mapper.map(understanding, catalog), catalog);
        assertRefused(mappingRefusal, "MAPPING_NOT_COMPLETE");
    }

    @Test void refusesMissingDuplicateAndDisorderedIndexes() {
        ProjectRobotCatalogSnapshot catalog = RobotTestFixtures.catalogSnapshot();
        BusinessTestUnderstanding understanding = understanding("Parcourir deux pages",
                List.of(
                        step("Ouvrir les élèves", List.of(), "La page est visible"),
                        step("Ouvrir les cours", List.of(), "La page est visible")),
                List.of("La page est visible"));
        var valid = mapper.map(understanding, catalog);

        assertRefused(assemble(understanding, copy(valid, List.of(valid.resolvedSteps().getFirst())), catalog),
                "STEP_MAPPING_MISSING");
        assertRefused(assemble(understanding, copy(valid,
                        List.of(valid.resolvedSteps().getFirst(), valid.resolvedSteps().getFirst())), catalog),
                "STEP_MAPPING_DUPLICATE");
        assertRefused(assemble(understanding, copy(valid,
                        List.of(valid.resolvedSteps().get(1), valid.resolvedSteps().get(0))), catalog),
                "STEP_MAPPING_ORDER_INVALID");
    }

    @Test void revalidatesArgumentsAndClosedRegistryBindings() {
        ProjectRobotCatalogSnapshot catalog = RobotTestFixtures.catalogSnapshot();
        BusinessTestUnderstanding understanding = understanding("Consulter les élèves",
                List.of(step("Ouvrir les élèves", List.of(), "La page est visible")),
                List.of("La page est visible"));
        var valid = mapper.map(understanding, catalog);
        var source = valid.resolvedSteps().getFirst();
        var invalidArgument = new BusinessToRobotMappingService.ResolvedStep(source.index(), source.capabilityType(),
                source.keywordName(), List.of("/interdite"), source.ruleId(), source.assertionReferences());
        assertRefused(assemble(understanding, copy(valid, List.of(invalidArgument)), catalog), "ARGUMENT_INVALID");

        var inventedBinding = new BusinessToRobotMappingService.ResolvedStep(source.index(),
                BusinessCapabilityType.PAGE_TITLE_VERIFICATION, "Mot-clé proposé par le LLM",
                List.of("Gestion des élèves"), source.ruleId(), source.assertionReferences());
        assertRefused(assemble(understanding, copy(valid, List.of(inventedBinding)), catalog), "BINDING_MISMATCH");
    }

    @Test void rejectsRobotSyntaxWithoutChangingTheMappedBusinessValue() {
        ProjectRobotCatalogSnapshot catalog = RobotTestFixtures.catalogSnapshot();
        String assertion = "Le titre ${EMPTY} est visible";
        BusinessTestUnderstanding understanding = understanding("Contrôler le titre",
                List.of(step("Vérifier le titre", List.of(), assertion)), List.of(assertion));

        var result = assemble(understanding, mapper.map(understanding, catalog), catalog);

        assertRefused(result, "PLAN_INVALID");
    }

    @Test void refusesAnotherProjectVersionRegistryOrSnapshotInstance() {
        ProjectRobotCatalogSnapshot catalog = RobotTestFixtures.catalogSnapshot();
        BusinessTestUnderstanding understanding = understanding("Consulter les élèves",
                List.of(step("Ouvrir les élèves", List.of(), "La page est visible")),
                List.of("La page est visible"));
        var valid = mapper.map(understanding, catalog);

        var wrongProject = copyContext(valid, UUID.randomUUID(), valid.catalogVersion(),
                valid.registryVersion(), valid.mappingRulesetVersion(), valid.sourceCatalog());
        assertRefused(assemble(understanding, wrongProject, catalog), "PROJECT_MISMATCH");

        var wrongVersion = copyContext(valid, valid.projectId(), 99L,
                valid.registryVersion(), valid.mappingRulesetVersion(), valid.sourceCatalog());
        assertRefused(assemble(understanding, wrongVersion, catalog), "CATALOG_VERSION_MISMATCH");

        var wrongRegistry = copyContext(valid, valid.projectId(), valid.catalogVersion(),
                "registry-inconnu", valid.mappingRulesetVersion(), valid.sourceCatalog());
        assertRefused(assemble(understanding, wrongRegistry, catalog), "REGISTRY_VERSION_MISMATCH");

        ProjectRobotCatalogSnapshot equalCopy = new ProjectRobotCatalogSnapshot(catalog.projectId(),
                catalog.configurationVersion(), catalog.profile(), catalog.resources(), catalog.keywords());
        assertRefused(assemble(understanding, valid, equalCopy), "CATALOG_SNAPSHOT_MISMATCH");
    }

    @Test void refusesExecutableAssertionThatIsUnassignedOrAmbiguous() {
        ProjectRobotCatalogSnapshot catalog = RobotTestFixtures.catalogSnapshot();
        BusinessTestUnderstanding unassigned = understanding("Ouvrir les élèves",
                List.of(step("Ouvrir les élèves", List.of(), "La page est visible")),
                List.of("Le titre Gestion des élèves est visible"));
        assertRefused(assemble(unassigned, mapper.map(unassigned, catalog), catalog), "ASSERTION_UNATTRIBUTED");

        String title = "Le titre Gestion des élèves est visible";
        BusinessTestUnderstanding ambiguous = understanding("Contrôler deux titres",
                List.of(step("Vérifier le titre", List.of(), ""), step("Vérifier le titre", List.of(), "")),
                List.of(title));
        assertRefused(assemble(ambiguous, mapper.map(ambiguous, catalog), catalog), "ASSERTION_AMBIGUOUS");
    }

    @Test void supportsTwoProjectsWithoutCrossProjectState() {
        ProjectRobotCatalogSnapshot first = RobotTestFixtures.catalogSnapshot();
        UUID secondId = UUID.randomUUID();
        ProjectRobotProfile profile = new ProjectRobotProfile(secondId, first.profile().catalogVersion(),
                first.profile().testSetupKeyword(), first.profile().testTeardownKeyword(), true, true);
        ProjectRobotCatalogSnapshot second = new ProjectRobotCatalogSnapshot(secondId, 8L, profile,
                first.resources(), first.keywords());
        BusinessTestUnderstanding understanding = understanding("Consulter les élèves",
                List.of(step("Ouvrir les élèves", List.of(), "La page est visible")),
                List.of("La page est visible"));

        assertThat(assemble(understanding, mapper.map(understanding, first), first).projectId())
                .isEqualTo(first.projectId());
        assertThat(assemble(understanding, mapper.map(understanding, second), second).projectId())
                .isEqualTo(secondId);
    }

    @Test void hasNoInfrastructureOrGenerationDependency() {
        assertThat(List.of(DeterministicRobotPlanAssembler.class.getDeclaredFields()))
                .extracting(Field::getType)
                .containsExactlyInAnyOrder(RobotCapabilityRegistry.class, RobotPlanValidator.class);
    }

    private RobotPlanAssemblyResult assemble(BusinessTestUnderstanding understanding,
                                             BusinessToRobotMappingService.MappingResult mapping,
                                             ProjectRobotCatalogSnapshot catalog) {
        return assembler.assemble(understanding,
                new BusinessUnderstandingValidationResult("COMPLETE", List.of(), List.of()), mapping, catalog);
    }

    private static void assertRefused(RobotPlanAssemblyResult result, String code) {
        assertThat(result.status()).isEqualTo(RobotPlanAssemblyStatus.NOT_ASSEMBLED);
        assertThat(result.plan()).isNull();
        assertThat(result.traces()).isEmpty();
        assertThat(result.diagnostics()).extracting(RobotPlanAssemblyIssue::code).contains(code);
    }

    private static BusinessTestUnderstanding understanding(String intent,
                                                            List<BusinessTestUnderstanding.BusinessStep> steps,
                                                            List<String> assertions) {
        return new BusinessTestUnderstanding(intent, List.of(), steps, List.of(), assertions,
                List.of(), List.of(), List.of(), List.of());
    }

    private static BusinessTestUnderstanding.BusinessStep step(String action, List<String> data, String assertion) {
        return new BusinessTestUnderstanding.BusinessStep(action, data, assertion);
    }

    private static BusinessToRobotMappingService.MappingResult copy(
            BusinessToRobotMappingService.MappingResult source,
            List<BusinessToRobotMappingService.ResolvedStep> resolved) {
        return new BusinessToRobotMappingService.MappingResult(source.status(), source.mappings(), source.blockers(),
                source.blockerCodes(), source.ruleIds(), resolved, source.diagnostics(), source.projectId(),
                source.catalogVersion(), source.registryVersion(), source.mappingRulesetVersion(),
                source.unassignedAssertionReferences(), source.ambiguousAssertionReferences(), source.sourceCatalog());
    }

    private static BusinessToRobotMappingService.MappingResult copyContext(
            BusinessToRobotMappingService.MappingResult source, UUID projectId, long catalogVersion,
            String registryVersion, String rulesetVersion, ProjectRobotCatalogSnapshot sourceCatalog) {
        return new BusinessToRobotMappingService.MappingResult(source.status(), source.mappings(), source.blockers(),
                source.blockerCodes(), source.ruleIds(), source.resolvedSteps(), source.diagnostics(), projectId,
                catalogVersion, registryVersion, rulesetVersion, source.unassignedAssertionReferences(),
                source.ambiguousAssertionReferences(), sourceCatalog);
    }
}
