package com.scholarmba.ai.robot.service;

import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.exception.InvalidRobotPlanException;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotStep;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RobotPlanValidatorTest {

    private final RobotPlanValidator validator = RobotTestFixtures.validator();

    @Test
    void acceptsOnlyCatalogKeywordsWithExpectedArguments() {
        RobotPlan plan = new RobotPlan("1.0", "Navigation vers les eleves", List.of(
                new RobotStep("Aller a la page EduPilot", List.of("/eleves")),
                new RobotStep("Verifier le shell EduPilot", List.of()),
                new RobotStep("Verifier le titre de page", List.of("Suivi individuel premium"))
        ));

        assertThatCode(() -> validator.validate(plan, RobotTestFixtures.catalogSnapshot())).doesNotThrowAnyException();
    }

    @Test
    void rejectsUnknownKeyword() {
        RobotPlan plan = planWith(new RobotStep("Evaluate", List.of("danger")));

        assertThatThrownBy(() -> validator.validate(plan, RobotTestFixtures.catalogSnapshot()))
                .isInstanceOf(InvalidRobotPlanException.class)
                .hasMessageContaining("non autorise");
    }

    @Test
    void rejectsWrongArgumentCount() {
        RobotPlan plan = planWith(new RobotStep("Verifier le shell EduPilot", List.of("extra")));

        assertThatThrownBy(() -> validator.validate(plan, RobotTestFixtures.catalogSnapshot()))
                .isInstanceOf(InvalidRobotPlanException.class)
                .hasMessageContaining("Nombre d'arguments");
    }

    @Test
    void rejectsRouteNotDeclaredByAngular() {
        RobotPlan plan = planWith(new RobotStep("Aller a la page EduPilot", List.of("/scenarios")));

        assertThatThrownBy(() -> validator.validate(plan, RobotTestFixtures.catalogSnapshot()))
                .isInstanceOf(InvalidRobotPlanException.class)
                .hasMessageContaining("Route EduPilot non autorisee");
    }

    @Test
    void rejectsRobotVariables() {
        RobotPlan plan = planWith(new RobotStep("Verifier le titre de page", List.of("${EMPTY}")));

        assertThatThrownBy(() -> validator.validate(plan, RobotTestFixtures.catalogSnapshot()))
                .isInstanceOf(InvalidRobotPlanException.class)
                .hasMessageContaining("variable Robot");
    }

    @Test
    void rejectsDangerousScenarioNames() {
        for (String name : List.of(
                "Scenario\n    Log To Console    injecte",
                "Scenario\rVerifier le shell EduPilot",
                "Scenario ${EMPTY}"
        )) {
            RobotPlan plan = new RobotPlan("1.0", name, List.of(
                    new RobotStep("Verifier le shell EduPilot", List.of())
            ));

            assertThatThrownBy(() -> validator.validate(plan, RobotTestFixtures.catalogSnapshot()))
                    .isInstanceOf(InvalidRobotPlanException.class);
        }
    }

    @Test
    void rejectsNewlinesTabsAndControlCharacters() {
        for (String value : List.of("Titre\nsuivant", "Titre\tsuivant", "Titre\u0000suivant")) {
            RobotPlan plan = planWith(new RobotStep("Verifier le titre de page", List.of(value)));
            assertThatThrownBy(() -> validator.validate(plan, RobotTestFixtures.catalogSnapshot()))
                    .isInstanceOf(InvalidRobotPlanException.class)
                    .hasMessageContaining("controle");
        }
    }

    @Test
    void rejectsLongNamesAndArguments() {
        RobotPlan longNamePlan = new RobotPlan("1.0", "a".repeat(121), List.of(
                new RobotStep("Verifier le shell EduPilot", List.of())
        ));
        RobotPlan longArgumentPlan = planWith(new RobotStep(
                "Verifier le titre de page", List.of("a".repeat(121))
        ));

        assertThatThrownBy(() -> validator.validate(longNamePlan, RobotTestFixtures.catalogSnapshot()))
                .isInstanceOf(InvalidRobotPlanException.class)
                .hasMessageContaining("longueur maximale");
        assertThatThrownBy(() -> validator.validate(longArgumentPlan, RobotTestFixtures.catalogSnapshot()))
                .isInstanceOf(InvalidRobotPlanException.class)
                .hasMessageContaining("longueur maximale");
    }

    @Test
    void rejectsRobotCellSeparators() {
        RobotPlan plan = planWith(new RobotStep("Verifier le titre de page", List.of("Titre  injecte")));

        assertThatThrownBy(() -> validator.validate(plan, RobotTestFixtures.catalogSnapshot()))
                .isInstanceOf(InvalidRobotPlanException.class)
                .hasMessageContaining("separateur");
    }

    @Test
    void acceptsAccentedUnicodeAndCommonPunctuation() {
        RobotPlan plan = planWith(new RobotStep(
                "Verifier le titre de page", List.of("Élèves : suivi premium, période 1 !")
        ));

        assertThatCode(() -> validator.validate(plan, RobotTestFixtures.catalogSnapshot())).doesNotThrowAnyException();
    }

    @Test
    void acceptsAValidButDeliberatelyIncorrectExpectedTitleForRunnerFailureTests() {
        RobotPlan plan = new RobotPlan("1.0", "Echec attendu", List.of(
                new RobotStep("Aller a la page EduPilot", List.of("/cours")),
                new RobotStep("Verifier le titre de page", List.of("Titre volontairement incorrect"))
        ));

        assertThatCode(() -> validator.validate(plan, RobotTestFixtures.catalogSnapshot())).doesNotThrowAnyException();
    }

    @Test
    void rejectsDoubleQuotesInsteadOfSilentlyChangingExpectedText() {
        RobotPlan plan = planWith(new RobotStep(
                "Verifier le titre de page", List.of("\"Eleves Scholar MBA\"")
        ));

        assertThatThrownBy(() -> validator.validate(plan, RobotTestFixtures.catalogSnapshot()))
                .isInstanceOf(InvalidRobotPlanException.class)
                .hasMessageContaining("caracteres non autorises");
    }

    private RobotPlan planWith(RobotStep step) {
        return new RobotPlan("1.0", "Scenario valide", List.of(step));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Ouvrir la page des cours et vérifier que son titre est « Cours »",
            "Vérifier les élèves : période d’été",
            "Vérifier le titre “Cours”",
            "Contrôler « Élèves » et “Évaluation”"
    })
    void acceptsAccentedNamesAndTypographicQuotesWithoutChangingTheName(String name) {
        RobotPlan plan = new RobotPlan("1.0", name, List.of(new RobotStep("Verifier le shell EduPilot", List.of())));
        assertThatCode(() -> validator.validate(plan, RobotTestFixtures.catalogSnapshot())).doesNotThrowAnyException();
        org.assertj.core.api.Assertions.assertThat(plan.name()).isEqualTo(name);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "« Cours »", "“Cours”", "\"Cours\"", "Titre\nSuite", "Titre\tSuite", "Titre  Suite",
            "${EMPTY}", "@{items}", "&{dict}", "%{HOME}", "Titre\u0000Suite", "Titre\u2028Suite", "Titre\u202eSuite"
    })
    void keepsArgumentValidationStrictEvenWithAnAcceptedQuotedName(String argument) {
        RobotPlan plan = new RobotPlan("1.0", "Vérifier « Cours »", List.of(new RobotStep("Verifier le titre de page", List.of(argument))));
        assertThatThrownBy(() -> validator.validate(plan, RobotTestFixtures.catalogSnapshot()))
                .isInstanceOf(InvalidRobotPlanException.class).hasMessageStartingWith("L'argument");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Titre\nSuite", "Titre\rSuite", "Titre\tSuite", "Titre\u0000Suite", "Titre\u007fSuite",
            "Titre\u2028Suite", "Titre\u2029Suite", "Titre\u202eSuite", "Titre\u200bSuite",
            "${EMPTY}", "@{items}", "&{dict}", "%{HOME}", "Titre  Suite", " Titre", "Titre ",
            "*** Settings ***", "Titre|Evaluate", "Titre\\Suite", "Titre;commande", "Titre\"Suite"
    })
    void preservesNameInjectionAndCellSeparatorProtections(String name) {
        RobotPlan plan = new RobotPlan("1.0", name, List.of(new RobotStep("Verifier le shell EduPilot", List.of())));
        assertThatThrownBy(() -> validator.validate(plan, RobotTestFixtures.catalogSnapshot()))
                .isInstanceOf(InvalidRobotPlanException.class);
    }

    @Test
    void quotedNamesStillRespectTheLengthLimit() {
        RobotPlan plan = new RobotPlan("1.0", "«" + "a".repeat(119) + "»", List.of(new RobotStep("Verifier le shell EduPilot", List.of())));
        assertThatThrownBy(() -> validator.validate(plan, RobotTestFixtures.catalogSnapshot()))
                .isInstanceOf(InvalidRobotPlanException.class).hasMessageContaining("longueur maximale");
    }
    @Test void acceptsLiteralPipeOnlyInTextArguments() {
        var plan=planWith(new RobotStep("Verifier le titre de page",List.of("Eleves | Scholar MBA")));
        assertThatCode(()->validator.validate(plan,RobotTestFixtures.catalogSnapshot())).doesNotThrowAnyException();
        for (String unsafe:List.of("Eleves |  Log", "Eleves |\nLog", "Eleves |\tLog", "${title} | Scholar MBA"))
            assertThatThrownBy(()->validator.validate(planWith(new RobotStep("Verifier le titre de page",List.of(unsafe))),RobotTestFixtures.catalogSnapshot()))
                    .isInstanceOf(InvalidRobotPlanException.class);
        assertThatThrownBy(()->validator.validate(planWith(new RobotStep("Aller a la page EduPilot",List.of("/eleves|/cours"))),RobotTestFixtures.catalogSnapshot()))
                .isInstanceOf(InvalidRobotPlanException.class);
    }

}
