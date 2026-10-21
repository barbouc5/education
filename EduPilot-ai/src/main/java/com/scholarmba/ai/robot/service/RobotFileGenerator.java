package com.scholarmba.ai.robot.service;

import com.scholarmba.ai.robot.model.GeneratedRobotScenario;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotStep;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.Locale;

@Component
public class RobotFileGenerator {

    private static final int MAX_FILE_BASENAME_LENGTH = 80;
    private static final String CELL_SEPARATOR = "    ";

    private final RobotPlanValidator validator;

    public RobotFileGenerator(RobotPlanValidator validator) {
        this.validator = validator;
    }

    public GeneratedRobotScenario generate(RobotPlan plan, ProjectRobotCatalogSnapshot catalog) {
        validator.validate(plan, catalog);

        StringBuilder source = new StringBuilder();
        source.append("*** Settings ***\n");
        catalog.resources().forEach(resource -> source.append("Resource").append(CELL_SEPARATOR)
                .append("../resources/").append(resource.relativePath()).append('\n'));
        source.append("Test Setup").append(CELL_SEPARATOR)
                .append(catalog.profile().testSetupKeyword()).append('\n')
                .append("Test Teardown").append(CELL_SEPARATOR)
                .append(catalog.profile().testTeardownKeyword()).append('\n')
                .append('\n').append("*** Test Cases ***\n").append(plan.name()).append('\n');

        for (RobotStep step : plan.steps()) {
            source.append(CELL_SEPARATOR).append(step.keyword());
            for (String argument : step.arguments()) {
                source.append(CELL_SEPARATOR).append(argument);
            }
            source.append('\n');
        }

        return new GeneratedRobotScenario(toFileName(plan.name()), source.toString());
    }

    private String toFileName(String scenarioName) {
        String normalized = Normalizer.normalize(scenarioName, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");

        if (normalized.isEmpty()) {
            normalized = "scenario";
        }
        if (normalized.length() > MAX_FILE_BASENAME_LENGTH) {
            normalized = normalized.substring(0, MAX_FILE_BASENAME_LENGTH).replaceFirst("-+$", "");
        }
        return normalized + ".robot";
    }
}
