package com.scholarmba.ai.robot.specification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BusinessRequirementCoverageTest {
    private static final String REQUEST = "Ouvrir la page des cours et vérifier que son titre est Cours.";
    private final BusinessUnderstandingValidator validator = new BusinessUnderstandingValidator();

    private static BusinessTestUnderstanding understanding(boolean navigation, String title) {
        var steps = new java.util.ArrayList<BusinessTestUnderstanding.BusinessStep>();
        if (navigation) steps.add(new BusinessTestUnderstanding.BusinessStep("Ouvrir la page des cours", List.of(), "La page des cours est ouverte"));
        if (title != null) steps.add(new BusinessTestUnderstanding.BusinessStep("Vérifier le titre de la page", List.of(), "Le titre est " + title));
        return new BusinessTestUnderstanding("Ouvrir les cours et vérifier le titre", List.of(), steps, List.of(),
                title == null ? List.of("La page des cours est ouverte") : List.of("Le titre est " + title),
                List.of(), List.of(), List.of(), List.of());
    }

    @Test void navigationAndExpectedTitleArePreservedAndAssemble() {
        var u = understanding(true, "Cours");
        var validation = validator.validate(u, REQUEST);
        assertThat(validation.complete()).isTrue();
        var catalog = RobotTestFixtures.catalogSnapshot();
        var mapping = new BusinessToRobotMappingService().map(u, catalog, validation.status());
        var assembly = new DeterministicRobotPlanAssembler(new RobotCapabilityRegistry(), new RobotPlanValidator()).assemble(u, validation, mapping, catalog);
        assertThat(assembly.status()).isEqualTo(RobotPlanAssemblyStatus.ASSEMBLED);
        assertThat(assembly.plan().steps()).extracting(step -> step.keyword())
                .containsExactly("Aller a la page EduPilot", "Verifier le titre de page");
        assertThat(assembly.plan().steps().get(1).arguments()).containsExactly("Cours");
    }

    @Test void navigationOnlyModelOutputIsAnOmissionAndIsNotRepaired() {
        var u = understanding(true, null);
        String before = u.toString();
        var result = validator.validate(u, REQUEST);
        assertThat(result.status()).isEqualTo("INCOMPLETE");
        assertThat(result.issues()).anyMatch(i -> i.code().equals("BUSINESS_REQUIREMENT_OMITTED") && i.blocking());
        assertThat(u.toString()).isEqualTo(before);
        assertThat(new BusinessToRobotMappingService().map(u, RobotTestFixtures.catalogSnapshot(), result.status()).status()).isEqualTo("NOT_EVALUATED");
    }

    @ParameterizedTest @ValueSource(strings = {"visible", "Formations", "Cours avancés", "cours"})
    void missingOrChangedExactTitleValueDoesNotCountAsCoverage(String title) {
        assertThat(validator.validate(understanding(true, title), REQUEST).issues())
                .anyMatch(i -> i.code().equals("BUSINESS_REQUIREMENT_OMITTED") && i.blocking());
    }

    @Test void expectedValueOnlyInNavigationDoesNotCountAsTitleVerification() {
        var u = understanding(true, null);
        assertThat(u.steps().getFirst().action()).contains("cours");
        assertThat(validator.validate(u, REQUEST).complete()).isFalse();
    }

    @Test void retainingAnotherAssertionDoesNotHideTheMissingTitleRequirement() {
        var u = new BusinessTestUnderstanding("Ouvrir les cours et vérifier le shell", List.of(),
                List.of(new BusinessTestUnderstanding.BusinessStep("Ouvrir la page des cours", List.of(), ""),
                        new BusinessTestUnderstanding.BusinessStep("Vérifier le shell EduPilot", List.of(), "Le shell EduPilot est visible")),
                List.of(), List.of("Le shell EduPilot est visible"), List.of(), List.of(), List.of(), List.of());
        assertThat(validator.validate(u, REQUEST + " Vérifier le shell EduPilot.").issues())
                .anyMatch(i -> i.code().equals("BUSINESS_REQUIREMENT_OMITTED"));
    }

    @Test void navigationOnlyRequestDoesNotAcquireATitleAssertion() {
        var u = understanding(true, null);
        assertThat(validator.validate(u, "Ouvrir la page des cours.").complete()).isTrue();
        assertThat(u.steps()).hasSize(1);
        assertThat(u.assertions()).containsExactly("La page des cours est ouverte");
    }

    @Test void presenceObservationDoesNotInventAnExactExpectedValue() {
        var u = new BusinessTestUnderstanding("Vérifier le niveau du cours", List.of(),
                List.of(new BusinessTestUnderstanding.BusinessStep("Vérifier que le niveau est renseigné", List.of(), "Le niveau est renseigné")),
                List.of(), List.of("Le niveau est renseigné"), List.of(), List.of(), List.of(), List.of());
        assertThat(validator.validate(u, "Vérifier que le niveau du cours est renseigné.").complete()).isTrue();
        assertThat(u.testData()).isEmpty();
    }

    @Test void missingRobotCapabilityRemainsAMappingRefusalDespiteFaithfulUnderstanding() {
        var u = understanding(true, "Cours");
        var validation = validator.validate(u, REQUEST);
        var full = RobotTestFixtures.catalogSnapshot();
        var catalog = new ProjectRobotCatalogSnapshot(full.projectId(), full.configurationVersion(), full.profile(), full.resources(),
                full.keywords().stream().filter(k -> !k.name().equals("Verifier le titre de page")).toList());
        var mapping = new BusinessToRobotMappingService().map(u, catalog, validation.status());
        assertThat(validation.complete()).isTrue();
        assertThat(mapping.status()).isEqualTo("CAPABILITY_MISSING");
        assertThat(new DeterministicRobotPlanAssembler(new RobotCapabilityRegistry(), new RobotPlanValidator())
                .assemble(u, validation, mapping, catalog).plan()).isNull();
    }

    @Test void alternativesAreAmbiguousRatherThanDemonstratedOmissions() {
        var result = validator.validate(understanding(true, null), "Ouvrir la page des cours et vérifier que son titre est Cours ou Formations.");
        assertThat(result.status()).isEqualTo("INCOMPLETE");
        assertThat(result.issues()).extracting(TestSpecificationIssue::code)
                .contains("BUSINESS_REQUIREMENT_AMBIGUOUS").doesNotContain("BUSINESS_REQUIREMENT_OMITTED");
    }

    @ParameterizedTest @ValueSource(strings = {
            "Vérifier que le titre est visible.", "Vérifier la présentation du titre.",
            "Ouvrir la page des cours sans vérifier son titre.",
            "Si la page est disponible, vérifier que son titre est Cours."})
    void unsupportedFormsNeverClaimDemonstratedOmission(String request) {
        assertThat(validator.validate(understanding(true, null), request).issues())
                .extracting(TestSpecificationIssue::code).doesNotContain("BUSINESS_REQUIREMENT_OMITTED");
    }

    @Test void unrecognizedTitleFormHasAnExplicitNonBlockingCoverageDiagnostic() {
        var result = validator.validate(understanding(true, null), "Vérifier la présentation du titre.");
        assertThat(result.issues()).anyMatch(i -> i.code().equals("BUSINESS_REQUIREMENT_COVERAGE_NOT_EVALUATED") && !i.blocking());
    }

    @Test void missingNavigationIsAlsoDetectedWhenTitleIsRetained() {
        assertThat(validator.validate(understanding(false, "Cours"), REQUEST).issues())
                .anyMatch(i -> i.code().equals("BUSINESS_REQUIREMENT_OMITTED") && i.message().contains("navigation"));
    }

    @Test void quotedConjunctionIsPartOfTheExpectedValueRatherThanAnAlternative() {
        assertThat(validator.validate(understanding(true, "Cours ou ateliers"),
                "Ouvrir la page des cours et vérifier que son titre est « Cours ou ateliers ».").complete()).isTrue();
    }

    @Test void titleMentionOutsideVerificationClauseDoesNotProveAnOmission() {
        assertThat(validator.validate(understanding(true, null),
                "Le titre est Cours. Vérifier que la page est ouverte.").issues())
                .extracting(TestSpecificationIssue::code).doesNotContain("BUSINESS_REQUIREMENT_OMITTED");
    }

    @Test void accentedTitleValueIsNotAnAlternativeKeyword() {
        assertThat(validator.validate(understanding(true, "Où"),
                "Ouvrir la page des cours et vérifier que son titre est Où.").complete()).isTrue();
    }

    @Test void promptPreservesRequirementsWithABusinessOnlyNavigationAndTitleExample() {
        String prompt = new BusinessUnderstandingPromptBuilder(new ObjectMapper()).build(REQUEST);
        assertThat(prompt).contains("Une navigation ne remplace jamais une vérification")
                .contains("toute valeur attendue fournie").contains("N'ajoute aucune exigence absente")
                .contains("\"action\":\"Vérifier le titre de la page\",\"data\":[],\"assertion\":\"Le titre est Cours\"")
                .contains("ne l'invente pas").doesNotContain("Verifier le titre de page", "keywordCandidate");
    }
}
