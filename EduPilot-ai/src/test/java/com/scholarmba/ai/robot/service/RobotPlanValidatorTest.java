package com.scholarmba.ai.robot.service;

import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.exception.InvalidRobotPlanException;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotStep;
import org.junit.jupiter.api.Test;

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
}
