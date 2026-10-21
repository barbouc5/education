package com.scholarmba.ai.robot.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.exception.InvalidRobotPlanException;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotStep;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

@Component
public class RobotPlanParser {

    private static final int MAX_JSON_LENGTH = 20_000;
    private static final String HORIZONTAL_CELL_SEPARATOR = "[ \\t]+";
    private static final Set<String> PLAN_FIELDS = Set.of("schemaVersion", "name", "steps");
    private static final Set<String> STEP_FIELDS = Set.of("keyword", "arguments");

    private final ObjectMapper objectMapper;

    public RobotPlanParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public RobotPlan parse(String json) {
        if (json == null || json.isBlank()) {
            throw new InvalidRobotPlanException("Le plan JSON est obligatoire");
        }
        if (json.length() > MAX_JSON_LENGTH) {
            throw new InvalidRobotPlanException("Le plan JSON depasse la taille maximale");
        }

        JsonNode root;
        try {
            root = objectMapper.readerFor(JsonNode.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(json);
        } catch (JsonProcessingException exception) {
            throw new InvalidRobotPlanException("Le plan doit contenir un unique objet JSON", exception);
        }

        requireObject(root, "Le plan doit etre un objet JSON");
        requireExactFields(root, PLAN_FIELDS, "plan");

        String schemaVersion = requireText(root, "schemaVersion", "plan");
        if (!"1.0".equals(schemaVersion)) {
            throw new InvalidRobotPlanException("schemaVersion doit etre exactement 1.0");
        }

        String name = normalizeScenarioName(requireText(root, "name", "plan"));
        JsonNode stepsNode = root.get("steps");
        if (stepsNode == null || !stepsNode.isArray()) {
            throw new InvalidRobotPlanException("steps doit etre un tableau");
        }
        if (stepsNode.isEmpty() || stepsNode.size() > 25) {
            throw new InvalidRobotPlanException("steps doit contenir entre 1 et 25 etapes");
        }

        List<RobotStep> steps = new ArrayList<>(stepsNode.size());
        for (int index = 0; index < stepsNode.size(); index++) {
            JsonNode stepNode = stepsNode.get(index);
            requireObject(stepNode, "L'etape " + index + " doit etre un objet JSON");
            requireExactFields(stepNode, STEP_FIELDS, "etape " + index);

            String keyword = requireText(stepNode, "keyword", "etape " + index);
            JsonNode argumentsNode = stepNode.get("arguments");
            if (argumentsNode == null || !argumentsNode.isArray()) {
                throw new InvalidRobotPlanException("arguments doit etre un tableau pour l'etape " + index);
            }

            List<String> arguments = new ArrayList<>(argumentsNode.size());
            for (JsonNode argumentNode : argumentsNode) {
                if (!argumentNode.isTextual()) {
                    throw new InvalidRobotPlanException("Tous les arguments doivent etre des chaines");
                }
                arguments.add(argumentNode.textValue());
            }
            steps.add(new RobotStep(keyword, arguments));
        }

        return new RobotPlan(schemaVersion, name, steps);
    }

    private String normalizeScenarioName(String name) {
        String normalized = name.replaceAll(HORIZONTAL_CELL_SEPARATOR, " ");
        if (normalized.startsWith(" ")) {
            normalized = normalized.substring(1);
        }
        if (normalized.endsWith(" ")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private void requireObject(JsonNode node, String message) {
        if (node == null || !node.isObject()) {
            throw new InvalidRobotPlanException(message);
        }
    }

    private String requireText(JsonNode object, String field, String context) {
        JsonNode value = object.get(field);
        if (value == null || !value.isTextual()) {
            throw new InvalidRobotPlanException(field + " doit etre une chaine dans " + context);
        }
        return value.textValue();
    }

    private void requireExactFields(JsonNode object, Set<String> expectedFields, String context) {
        Set<String> actualFields = new HashSet<>();
        Iterator<String> fieldNames = object.fieldNames();
        fieldNames.forEachRemaining(actualFields::add);
        if (!actualFields.equals(expectedFields)) {
            throw new InvalidRobotPlanException("Proprietes invalides dans " + context);
        }
    }
}
