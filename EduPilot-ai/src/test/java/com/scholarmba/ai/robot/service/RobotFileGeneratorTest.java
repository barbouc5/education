package com.scholarmba.ai.robot.service;

import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.model.GeneratedRobotScenario;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotStep;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RobotFileGeneratorTest {

    private final RobotFileGenerator generator = new RobotFileGenerator(RobotTestFixtures.validator());

    @Test
    void generatesDeterministicRobotSourceAndFileName() {
        RobotPlan plan = new RobotPlan("1.0", "Afficher la page des eleves", List.of(
                new RobotStep("Aller a la page EduPilot", List.of("/eleves")),
                new RobotStep("Verifier le shell EduPilot", List.of()),
                new RobotStep("Verifier le titre de page", List.of("Suivi individuel premium"))
        ));

        GeneratedRobotScenario first = generator.generate(plan, RobotTestFixtures.catalogSnapshot());
        GeneratedRobotScenario second = generator.generate(plan, RobotTestFixtures.catalogSnapshot());

        assertThat(second).isEqualTo(first);
        assertThat(first.fileName()).isEqualTo("afficher-la-page-des-eleves.robot");
        assertThat(first.robotSource()).isEqualTo("""
                *** Settings ***
                Resource    ../resources/common.robot
                Test Setup    Ouvrir le navigateur
                Test Teardown    Fermer le navigateur avec diagnostic

                *** Test Cases ***
                Afficher la page des eleves
                    Aller a la page EduPilot    /eleves
                    Verifier le shell EduPilot
                    Verifier le titre de page    Suivi individuel premium
                """);
        assertThat(first.robotSource()).doesNotContain("\r");
        assertThat(first.robotSource()).endsWith("\n");
    }

    @Test
    void normalizesAccentsInFileName() {
        RobotPlan plan = new RobotPlan("1.0", "Vérifier l'élève", List.of(
                new RobotStep("Verifier le shell EduPilot", List.of())
        ));

        assertThat(generator.generate(plan, RobotTestFixtures.catalogSnapshot()).fileName())
                .isEqualTo("verifier-l-eleve.robot");
    }

    @Test
    void preservesQuotedBusinessNameInRobotSourceAndNormalizesOnlyTheFileName() {
        String name = "Ouvrir la page des cours et vérifier que son titre est « Cours »";
        RobotPlan plan = new RobotPlan("1.0", name, List.of(
                new RobotStep("Aller a la page EduPilot", List.of("/cours")),
                new RobotStep("Verifier le titre de page", List.of("Cours"))));
        GeneratedRobotScenario generated = generator.generate(plan, RobotTestFixtures.catalogSnapshot());
        assertThat(plan.name()).isEqualTo(name);
        assertThat(generated.robotSource()).contains("*** Test Cases ***\n" + name + "\n")
                .contains("    Verifier le titre de page    Cours\n");
        assertThat(generated.fileName()).isEqualTo("ouvrir-la-page-des-cours-et-verifier-que-son-titre-est-cours.robot");
    }

    @Test
    void displayPathCharactersNeverBecomeArtifactPathSeparators() {
        RobotPlan plan = new RobotPlan("1.0", "Vérifier ../cours : « Cours »", List.of(new RobotStep("Verifier le shell EduPilot", List.of())));
        GeneratedRobotScenario generated = generator.generate(plan, RobotTestFixtures.catalogSnapshot());
        assertThat(generated.fileName()).isEqualTo("verifier-cours-cours.robot").doesNotContain("/", "\\", "..");
        assertThat(generated.robotSource()).contains("\nVérifier ../cours : « Cours »\n");
    }
}
