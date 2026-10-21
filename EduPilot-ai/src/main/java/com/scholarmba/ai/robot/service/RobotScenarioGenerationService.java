package com.scholarmba.ai.robot.service;

import com.scholarmba.ai.ollama.OllamaClient;
import com.scholarmba.ai.robot.exception.InvalidBusinessScenarioException;
import com.scholarmba.ai.robot.exception.InvalidRobotPlanException;
import com.scholarmba.ai.robot.exception.MalformedOllamaResponseException;
import com.scholarmba.ai.robot.exception.RejectedRobotPlanException;
import com.scholarmba.ai.robot.model.GeneratedRobotScenario;
import com.scholarmba.ai.robot.model.PublishedRobotSuite;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotScenarioGenerationResult;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.UUID;

@Service
public class RobotScenarioGenerationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(RobotScenarioGenerationService.class);
    static final int MIN_SCENARIO_LENGTH = 10;
    static final int MAX_SCENARIO_LENGTH = 4_000;
    private static final int MAX_GENERATION_ATTEMPTS = 2;
    private static final int MAX_LOG_REASON_LENGTH = 300;
    private static final String NAVIGATION_KEYWORD = "Aller a la page EduPilot";
    private static final Map<String, String> EXPLICIT_PAGE_ROUTES = explicitPageRoutes();

    private final OllamaClient ollamaClient;
    private final RobotScenarioPromptBuilder promptBuilder;
    private final RobotPlanParser planParser;
    private final RobotPlanValidator planValidator;
    private final RobotFileGenerator fileGenerator;
    private final RobotSuitePublisher suitePublisher;
    private final ProjectRobotCatalogService catalogService;

    public RobotScenarioGenerationService(
            OllamaClient ollamaClient,
            RobotScenarioPromptBuilder promptBuilder,
            RobotPlanParser planParser,
            RobotPlanValidator planValidator,
            RobotFileGenerator fileGenerator,
            RobotSuitePublisher suitePublisher,
            ProjectRobotCatalogService catalogService
    ) {
        this.ollamaClient = ollamaClient;
        this.promptBuilder = promptBuilder;
        this.planParser = planParser;
        this.planValidator = planValidator;
        this.fileGenerator = fileGenerator;
        this.suitePublisher = suitePublisher;
        this.catalogService = catalogService;
    }

    public RobotScenarioGenerationResult generate(String businessScenario, UUID projectId) {
        validateBusinessScenario(businessScenario);
        ProjectRobotCatalogSnapshot catalog = catalogService.loadRequiredForGeneration(projectId);
        String failedStage = null;
        String failureReason = null;

        for (int attempt = 1; attempt <= MAX_GENERATION_ATTEMPTS; attempt++) {
            String prompt = attempt == 1
                    ? promptBuilder.build(businessScenario, catalog)
                    : promptBuilder.buildCorrection(businessScenario, catalog, failedStage, failureReason);
            String rawJson = ollamaClient.generateJson(prompt);

            RobotPlan plan;
            try {
                plan = planParser.parse(rawJson);
            } catch (InvalidRobotPlanException exception) {
                failedStage = "parsing";
                failureReason = safeReason(exception);
                logRejection(failedStage, attempt, failureReason);
                if (attempt < MAX_GENERATION_ATTEMPTS) {
                    continue;
                }
                throw new MalformedOllamaResponseException(
                        "Ollama a retourne un JSON de plan malforme apres correction", exception
                );
            }

            try {
                planValidator.validate(plan, catalog);
                validateExplicitPageRoute(businessScenario, plan);
            } catch (InvalidRobotPlanException exception) {
                failedStage = "validation";
                failureReason = safeReason(exception);
                logRejection(failedStage, attempt, failureReason);
                if (attempt < MAX_GENERATION_ATTEMPTS) {
                    continue;
                }
                throw new RejectedRobotPlanException(
                        "Le plan propose par Ollama a ete refuse apres correction", exception
                );
            }

            if (attempt > 1) {
                LOGGER.info("Plan Robot accepte apres correction correctedStage={} attempt={}", failedStage, attempt);
            }
            return generateAndPublish(plan, catalog);
        }

        throw new IllegalStateException("Nombre de tentatives de generation Robot invalide");
    }

    private void validateExplicitPageRoute(String businessScenario, RobotPlan plan) {
        String normalizedScenario = Normalizer.normalize(businessScenario, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT);
        Set<String> expectedRoutes = EXPLICIT_PAGE_ROUTES.entrySet().stream()
                .filter(entry -> normalizedScenario.contains(entry.getKey()))
                .map(Map.Entry::getValue)
                .collect(Collectors.toSet());
        // A scenario can legitimately navigate through several named pages.
        if (expectedRoutes.size() != 1) {
            return;
        }
        String expectedRoute = expectedRoutes.iterator().next();
        plan.steps().stream()
                .filter(step -> NAVIGATION_KEYWORD.equals(step.keyword()))
                .findFirst()
                .filter(step -> !expectedRoute.equals(step.arguments().get(0)))
                .ifPresent(step -> {
                    throw new InvalidRobotPlanException(
                            "La page explicitement demandee requiert la route " + expectedRoute
                    );
                });
    }

    private static Map<String, String> explicitPageRoutes() {
        Map<String, String> routes = new LinkedHashMap<>();
        routes.put("page des cours", "/cours");
        routes.put("page de cours", "/cours");
        routes.put("page des classes", "/classes");
        routes.put("page de classes", "/classes");
        routes.put("page des eleves", "/eleves");
        routes.put("page des enseignants", "/enseignants");
        routes.put("page des notes", "/notes");
        routes.put("page des absences", "/absences");
        routes.put("page des bulletins", "/bulletins");
        routes.put("page d'administration", "/administration");
        routes.put("tableau de bord", "/dashboard");
        return Map.copyOf(routes);
    }

    private RobotScenarioGenerationResult generateAndPublish(RobotPlan plan, ProjectRobotCatalogSnapshot catalog) {
        GeneratedRobotScenario generated = fileGenerator.generate(plan, catalog);
        PublishedRobotSuite published = suitePublisher.publish(generated);
        return new RobotScenarioGenerationResult(
                plan,
                published.fileName(),
                generated.robotSource(),
                true,
                catalog.configurationVersion()
        );
    }

    private void logRejection(String stage, int attempt, String reason) {
        LOGGER.warn("Plan Robot rejete stage={} attempt={} reason={}", stage, attempt, reason);
    }

    private String safeReason(InvalidRobotPlanException exception) {
        String message = exception.getMessage() == null ? "motif indisponible" : exception.getMessage();
        String sanitized = message.replaceAll("[\\p{Cntrl}]", " ").replaceAll(" +", " ").trim();
        return sanitized.length() <= MAX_LOG_REASON_LENGTH
                ? sanitized
                : sanitized.substring(0, MAX_LOG_REASON_LENGTH) + "...";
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
