package com.scholarmba.ai.robot.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.exception.InvalidRobotPlanException;
import com.scholarmba.ai.robot.model.RobotPlan;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RobotPlanParserTest {

    private final RobotPlanParser parser = new RobotPlanParser(new ObjectMapper());

    @Test
    void parsesAStrictValidPlan() {
        RobotPlan plan = parser.parse("""
                {
                  "schemaVersion": "1.0",
                  "name": "Afficher les eleves",
                  "steps": [
                    {"keyword": "Aller a la page EduPilot", "arguments": ["/eleves"]},
                    {"keyword": "Verifier le shell EduPilot", "arguments": []}
                  ]
                }
                """);

        assertThat(plan.schemaVersion()).isEqualTo("1.0");
        assertThat(plan.name()).isEqualTo("Afficher les eleves");
        assertThat(plan.steps()).hasSize(2);
        assertThat(plan.steps().getFirst().arguments()).containsExactly("/eleves");
    }

    @Test
    void normalizesMultipleSpacesAndTabsOnlyInScenarioName() {
        RobotPlan plan = parser.parse("""
                {
                  "schemaVersion":"1.0",
                  "name":"  Verifier   le\\ttitre  ",
                  "steps":[{"keyword":"Verifier le titre de page","arguments":["Titre  attendu\\tbrut"]}]
                }
                """);

        assertThat(plan.name()).isEqualTo("Verifier le titre");
        assertThat(plan.steps().getFirst().arguments()).containsExactly("Titre  attendu\tbrut");
    }

    @Test
    void preservesAnAlreadyValidScenarioName() {
        RobotPlan plan = parser.parse("""
                {"schemaVersion":"1.0","name":"Verifier le titre des cours",
                 "steps":[{"keyword":"Verifier le shell EduPilot","arguments":[]}]}
                """);

        assertThat(plan.name()).isEqualTo("Verifier le titre des cours");
    }

    @Test
    void rejectsMarkdownAroundJson() {
        assertThatThrownBy(() -> parser.parse("""
                ```json
                {"schemaVersion":"1.0","name":"Scenario","steps":[]}
                ```
                """))
                .isInstanceOf(InvalidRobotPlanException.class);
    }

    @Test
    void rejectsASecondJsonValue() {
        assertThatThrownBy(() -> parser.parse("""
                {"schemaVersion":"1.0","name":"Scenario","steps":[{"keyword":"Verifier le shell EduPilot","arguments":[]}]}
                {"unexpected":true}
                """))
                .isInstanceOf(InvalidRobotPlanException.class);
    }

    @Test
    void rejectsUnknownProperties() {
        assertThatThrownBy(() -> parser.parse("""
                {
                  "schemaVersion":"1.0",
                  "name":"Scenario",
                  "steps":[{"keyword":"Verifier le shell EduPilot","arguments":[],"extra":true}]
                }
                """))
                .isInstanceOf(InvalidRobotPlanException.class);
    }

    @Test
    void rejectsWrongSchemaVersionAndEmptySteps() {
        assertThatThrownBy(() -> parser.parse("""
                {"schemaVersion":"2.0","name":"Scenario","steps":[]}
                """))
                .isInstanceOf(InvalidRobotPlanException.class);
    }

    @Test
    void rejectsNonStringArguments() {
        assertThatThrownBy(() -> parser.parse("""
                {
                  "schemaVersion":"1.0",
                  "name":"Scenario",
                  "steps":[{"keyword":"Verifier le titre de page","arguments":[42]}]
                }
                """))
                .isInstanceOf(InvalidRobotPlanException.class)
                .hasMessageContaining("chaines");
    }

    @Test
    void rejectsMoreThanTwentyFiveSteps() {
        String step = "{\"keyword\":\"Verifier le shell EduPilot\",\"arguments\":[]}";
        String json = "{\"schemaVersion\":\"1.0\",\"name\":\"Scenario\",\"steps\":["
                + String.join(",", java.util.Collections.nCopies(26, step)) + "]}";

        assertThatThrownBy(() -> parser.parse(json))
                .isInstanceOf(InvalidRobotPlanException.class);
    }
}
