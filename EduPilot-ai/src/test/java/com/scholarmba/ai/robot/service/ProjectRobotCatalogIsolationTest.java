package com.scholarmba.ai.robot.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeyword;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotProfile;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotResource;
import com.scholarmba.ai.robot.exception.InvalidRobotPlanException;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotStep;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProjectRobotCatalogIsolationTest {
    private final RobotPlanValidator validator = new RobotPlanValidator();

    @Test
    void promptContainsOnlyKeywordsFromSelectedProject() {
        ProjectRobotCatalogSnapshot projectB = projectBCatalog();

        String prompt = new RobotScenarioPromptBuilder(new ObjectMapper())
                .build("Verifier la page principale de l application B", projectB);

        assertThat(prompt).contains("Verifier la page Application B")
                .doesNotContain("Aller a la page EduPilot")
                .doesNotContain("Verifier le shell EduPilot")
                .doesNotContain("Verifier le titre de page");
    }

    @Test
    void validatorRejectsKeywordOwnedByAnotherProject() {
        RobotPlan edupilotPlan = new RobotPlan("1.0", "Scenario valide", List.of(
                new RobotStep("Verifier le shell EduPilot", List.of())
        ));
        RobotPlan projectBPlan = new RobotPlan("1.0", "Scenario valide", List.of(
                new RobotStep("Verifier la page Application B", List.of())
        ));

        assertThatThrownBy(() -> validator.validate(edupilotPlan, projectBCatalog()))
                .isInstanceOf(InvalidRobotPlanException.class)
                .hasMessageContaining("non autorise");
        assertThatCode(() -> validator.validate(projectBPlan, projectBCatalog()))
                .doesNotThrowAnyException();
    }

    @Test
    void generatorImportsOnlyResourcesFromSelectedProject() {
        RobotPlan plan = new RobotPlan("1.0", "Scenario Application B", List.of(
                new RobotStep("Verifier la page Application B", List.of())
        ));

        String source = new RobotFileGenerator(validator).generate(plan, projectBCatalog()).robotSource();

        assertThat(source).contains("Resource    ../resources/application-b.resource")
                .doesNotContain("common.robot")
                .contains("Test Setup    Demarrer Application B")
                .contains("Test Teardown    Fermer Application B");
    }

    private ProjectRobotCatalogSnapshot projectBCatalog() {
        UUID projectId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID resourceId = UUID.fromString("00000000-0000-0000-0000-000000002002");
        return new ProjectRobotCatalogSnapshot(
                projectId,
                4,
                new ProjectRobotProfile(projectId, "1.0", "Demarrer Application B",
                        "Fermer Application B", true, true),
                List.of(new ProjectRobotResource(resourceId, "application-b", "Application B",
                        "application-b.resource", null, 0)),
                List.of(new ProjectRobotKeyword(UUID.randomUUID(), resourceId,
                        "Verifier la page Application B", "verifierlapageapplicationb", null, 0, List.of()))
        );
    }
}
