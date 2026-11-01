package com.scholarmba.ai.robot.service;

import com.scholarmba.ai.robot.catalog.RobotArgumentDefinition;
import com.scholarmba.ai.robot.catalog.RobotKeywordDefinition;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.exception.InvalidRobotPlanException;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotStep;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

@Component
public class RobotPlanValidator {

    private static final int MAX_NAME_LENGTH = 120;
    private static final int MAX_ARGUMENT_LENGTH = 200;
    private static final Pattern ROBOT_VARIABLE = Pattern.compile("[$@&%]\\{");
    private static final Pattern SAFE_NAME_TEXT = Pattern.compile("[\\p{L}\\p{N} .,'’«»“”()\\-/:!?]+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern SAFE_ARGUMENT_TEXT = Pattern.compile("[\\p{L}\\p{N} .,'’()\\-/:!?]+", Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern SAFE_TEXT_ARGUMENT = Pattern.compile("[\\p{L}\\p{N} .,'’()\\-/:!?|]+", Pattern.UNICODE_CHARACTER_CLASS);

    public void validate(RobotPlan plan, ProjectRobotCatalogSnapshot catalog) {
        if (plan == null) {
            throw new InvalidRobotPlanException("Le plan Robot est obligatoire");
        }
        if (!"1.0".equals(plan.schemaVersion())) {
            throw new InvalidRobotPlanException("schemaVersion doit etre exactement 1.0");
        }
        validateSafeText(plan.name(), MAX_NAME_LENGTH, "Le nom du scenario", SAFE_NAME_TEXT);
        if (plan.steps() == null || plan.steps().isEmpty() || plan.steps().size() > 25) {
            throw new InvalidRobotPlanException("Le plan doit contenir entre 1 et 25 etapes");
        }

        for (RobotStep step : plan.steps()) {
            validateStep(step, catalog);
        }
    }

    private void validateStep(RobotStep step, ProjectRobotCatalogSnapshot catalog) {
        if (step == null || step.keyword() == null) {
            throw new InvalidRobotPlanException("Etape ou mot-cle manquant");
        }
        RobotKeywordDefinition definition = catalog.toLegacyCatalog().keywords().stream()
                .filter(candidate -> candidate.name().equals(step.keyword()))
                .findFirst()
                .orElseThrow(() -> new InvalidRobotPlanException("Mot-cle Robot non autorise : " + step.keyword()));

        List<String> arguments = step.arguments();
        if (arguments == null || arguments.size() != definition.arguments().size()) {
            throw new InvalidRobotPlanException("Nombre d'arguments invalide pour : " + step.keyword());
        }

        for (int index = 0; index < arguments.size(); index++) {
            validateArgument(arguments.get(index), definition.arguments().get(index));
        }
    }

    private void validateArgument(String value, RobotArgumentDefinition definition) {
        int maximumLength = Math.min(definition.maxLength(), MAX_ARGUMENT_LENGTH);
        validateSafeText(value, maximumLength, "L'argument " + definition.name(),
                "TEXT".equals(definition.type()) ? SAFE_TEXT_ARGUMENT : SAFE_ARGUMENT_TEXT);

        if ("ROUTE".equals(definition.type()) && !definition.allowedValues().contains(value)) {
            throw new InvalidRobotPlanException("Route EduPilot non autorisee : " + value);
        }
        if (!"ROUTE".equals(definition.type()) && !"TEXT".equals(definition.type())) {
            throw new InvalidRobotPlanException("Type d'argument inconnu dans le catalogue");
        }
    }

    private void validateSafeText(String value, int maximumLength, String label, Pattern allowedText) {
        if (value == null || value.isBlank()) {
            throw new InvalidRobotPlanException(label + " est obligatoire");
        }
        if (!value.equals(value.trim())) {
            throw new InvalidRobotPlanException(label + " ne doit pas commencer ou finir par un espace");
        }
        if (value.length() > maximumLength) {
            throw new InvalidRobotPlanException(label + " depasse la longueur maximale");
        }
        if (ROBOT_VARIABLE.matcher(value).find()) {
            throw new InvalidRobotPlanException(label + " contient une variable Robot interdite");
        }
        if (value.chars().anyMatch(Character::isISOControl)) {
            throw new InvalidRobotPlanException(label + " contient un caractere de controle");
        }
        if (value.contains("  ")) {
            throw new InvalidRobotPlanException(label + " contient un separateur de cellule Robot");
        }
        if (!allowedText.matcher(value).matches()) {
            throw new InvalidRobotPlanException(label + " contient des caracteres non autorises");
        }
    }
}
