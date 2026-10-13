package com.scholarmba.ai.robot.service;

import com.scholarmba.ai.ollama.OllamaClient;
import com.scholarmba.ai.robot.exception.InvalidBusinessScenarioException;
import com.scholarmba.ai.robot.exception.InvalidRobotPlanException;
import com.scholarmba.ai.robot.exception.MalformedOllamaResponseException;
import com.scholarmba.ai.robot.exception.RejectedRobotPlanException;
import com.scholarmba.ai.robot.model.GeneratedRobotScenario;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotScenarioGenerationResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class RobotScenarioGenerationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(RobotScenarioGenerationService.class);
    static final int MIN_SCENARIO_LENGTH = 10;
    static final int MAX_SCENARIO_LENGTH = 4_000;

    private final OllamaClient ollamaClient;
    private final RobotScenarioPromptBuilder promptBuilder;
    private final RobotPlanParser planParser;
    private final RobotPlanValidator planValidator;
    private final RobotFileGenerator fileGenerator;

    public RobotScenarioGenerationService(
            OllamaClient ollamaClient,
            RobotScenarioPromptBuilder promptBuilder,
            RobotPlanParser planParser,
            RobotPlanValidator planValidator,
            RobotFileGenerator fileGenerator
    ) {
        this.ollamaClient = ollamaClient;
        this.promptBuilder = promptBuilder;
        this.planParser = planParser;
        this.planValidator = planValidator;
        this.fileGenerator = fileGenerator;
    }

    public RobotScenarioGenerationResult generate(String businessScenario) {
        validateBusinessScenario(businessScenario);
        String rawJson = ollamaClient.generateJson(promptBuilder.build(businessScenario));

        RobotPlan plan;
        try {
            plan = planParser.parse(rawJson);
        } catch (InvalidRobotPlanException exception) {
            LOGGER.warn("Echec du parsing du plan Ollama : {}", exception.getMessage());
            throw new MalformedOllamaResponseException("Ollama a retourne un JSON de plan malforme", exception);
        }

        try {
            planValidator.validate(plan);
        } catch (InvalidRobotPlanException exception) {
            throw new RejectedRobotPlanException("Le plan propose par Ollama a ete refuse", exception);
        }

        GeneratedRobotScenario generated = fileGenerator.generate(plan);
        return new RobotScenarioGenerationResult(plan, generated.fileName(), generated.robotSource());
    }

    private void validateBusinessScenario(String businessScenario) {
        if (businessScenario == null || businessScenario.isBlank()) {
            throw new InvalidBusinessScenarioException("Le scenario metier est obligatoire");
        }
        if (businessScenario.length() < MIN_SCENARIO_LENGTH
                || businessScenario.length() > MAX_SCENARIO_LENGTH) {
            throw new InvalidBusinessScenarioException(
                    "Le scenario metier doit contenir entre 10 et 4000 caracteres"
            );
        }
    }
}
