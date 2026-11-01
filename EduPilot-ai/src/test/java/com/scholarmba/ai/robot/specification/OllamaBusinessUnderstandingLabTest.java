package com.scholarmba.ai.robot.specification;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.ollama.RestTemplateOllamaClient;
import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.exception.OllamaUnavailableException;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Opt-in real Ollama component test. No Spring context, database, admission, Runner or REST preview. */
@EnabledIfSystemProperty(named = "edupilot.lab.ollama.enabled", matches = "true")
class OllamaBusinessUnderstandingLabTest {
    private static final String REQUEST = "Ouvrir la page des cours et vérifier que son titre est « Cours ».";

    @Test
    void analyzesRealModelOutputUsingExistingBusinessComponents() throws Exception {
        String url = required("edupilot.lab.ollama.url");
        String model = required("edupilot.lab.ollama.model");
        assertThat(model).isEqualTo("gemma2:2b");
        assertThat(url).isIn("http://127.0.0.1:11434/api/generate",
                "http://host.docker.internal:11434/api/generate");
        Path directory = Path.of(required("edupilot.lab.ollama.output")).toAbsolutePath();
        Files.createDirectory(directory); // Never overwrite an earlier capture.
        ObjectMapper json = new ObjectMapper().findAndRegisterModules();
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("startedAt", Instant.now().toString());
        report.put("businessRequest", REQUEST);
        report.put("model", model);
        report.put("url", url);
        report.put("ragEnabled", false);
        report.put("scope", "ISOLATED_COMPONENTS_NOT_V4_ADMITTED_NOT_PREVIEW_OR_DRAFT");
        report.put("catalogSource", "RobotTestFixtures.catalogSnapshot: in-memory seed contracts, no certification");
        for (String step : new String[]{"transport", "jsonSyntax", "rootObject", "businessSchema",
                "businessValidation", "mapping", "assembly"}) report.put(step, "NOT_RUN");
        String stage = "transport";
        try {
            // Bounds protect only this opt-in harness; production timeout configuration is unchanged.
            var factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(5_000);
            factory.setReadTimeout(180_000);
            RestTemplate http = new RestTemplate(new BufferingClientHttpRequestFactory(factory));
            http.getInterceptors().add((request, body, execution) -> {
                var response = execution.execute(request, body);
                try {
                    report.put("httpStatus", response.getStatusCode().value());
                    Files.write(directory.resolve("ollama-http-response.json"), response.getBody().readAllBytes());
                    return response;
                } catch (Exception exception) {
                    response.close();
                    throw exception;
                }
            });
            var client = new RestTemplateOllamaClient(http, url, model,
                    directory.resolve("ollama-request.json").toString(), json);
            String prompt = new BusinessUnderstandingPromptBuilder(json).build(REQUEST, java.util.List.of());
            Files.writeString(directory.resolve("prompt.txt"), prompt, StandardCharsets.UTF_8);
            String raw = client.generateJson(prompt); // Exactly one real call, no retry/fallback.
            Files.writeString(directory.resolve("ollama-response.txt"), raw, StandardCharsets.UTF_8);
            report.put("transport", "PASS");
            stage = "jsonSyntax";
            String normalized = TestSpecificationAnalysisService.normalizeJson(raw);
            Files.writeString(directory.resolve("normalized-response.txt"), normalized, StandardCharsets.UTF_8);
            JsonNode tree = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(normalized);
            report.put("jsonSyntax", tree == null || tree.isMissingNode() ? "EMPTY" : "PASS");
            stage = "rootObject";
            if (tree == null || !tree.isObject()) throw new IllegalArgumentException("JSON root must be an object");
            report.put("rootObject", "PASS");
            stage = "businessSchema";
            // The same compatibility transformations as analyzeWithEvidence; no alternative parser or repair.
            var understanding = TestSpecificationAnalysisService.promoteStepAssertions(json.treeToValue(
                    TestSpecificationAnalysisService.normalizeUnderstandingListFields(
                            TestSpecificationAnalysisService.withoutRobotCandidates(tree)), BusinessTestUnderstanding.class));
            report.put("businessSchema", "PASS");
            report.put("understanding", understanding);
            stage = "businessValidation";
            var validation = new BusinessUnderstandingValidator().validate(understanding, REQUEST);
            report.put("businessValidation", validation);
            stage = "mapping";
            var catalog = RobotTestFixtures.catalogSnapshot();
            var mapping = new BusinessToRobotMappingService().map(understanding, catalog, validation.status());
            report.put("mapping", mapping);
            stage = "assembly";
            var assembly = new DeterministicRobotPlanAssembler(new RobotCapabilityRegistry(), new RobotPlanValidator())
                    .assemble(understanding, validation, mapping, catalog);
            report.put("assembly", assembly);
            boolean allowed = assembly.status() == RobotPlanAssemblyStatus.ASSEMBLED
                    && validation.issues().stream().noneMatch(TestSpecificationIssue::blocking)
                    && mapping.blockers().isEmpty();
            report.put("generationAllowedInFixture", allowed);
            boolean navigationPresent = allowed && assembly.plan().steps().stream().anyMatch(step ->
                    step.keyword().equals("Aller a la page EduPilot") && step.arguments().equals(java.util.List.of("/cours")));
            boolean titlePresent = allowed && assembly.plan().steps().stream().anyMatch(step ->
                    step.keyword().equals("Verifier le titre de page") && step.arguments().equals(java.util.List.of("Cours")));
            report.put("expectedNavigationPresent", navigationPresent);
            report.put("expectedTitleAssertionPresent", titlePresent);
            report.put("outcome", !allowed ? "REFUSED" : navigationPresent && titlePresent ? "ASSEMBLED" : "PLAN_EXPECTATION_MISMATCH");
        } catch (Exception exception) {
            report.put(stage, "ERROR");
            report.put("errorStage", stage);
            report.put("errorType", exception.getClass().getSimpleName());
            report.put("errorCategory", TestSpecificationAnalysisService.malformedResponseCategory(exception));
            if (exception instanceof OllamaUnavailableException unavailable)
                report.put("transportCategory", unavailable.category());
            report.put("outcome", "ERROR");
        } finally {
            report.put("finishedAt", Instant.now().toString());
            json.writerWithDefaultPrettyPrinter().writeValue(directory.resolve("report.json").toFile(), report);
            System.out.println("Isolated Ollama report: " + directory.resolve("report.json"));
        }
        assertThat(report.get("outcome")).as("See report.json and captures; no certification or preview admission tested")
                .isEqualTo("ASSEMBLED");
        var assembly = (RobotPlanAssemblyResult) report.get("assembly");
        assertThat(assembly.plan().steps()).anySatisfy(step -> {
            assertThat(step.keyword()).isEqualTo("Aller a la page EduPilot");
            assertThat(step.arguments()).containsExactly("/cours");
        }).anySatisfy(step -> {
            assertThat(step.keyword()).isEqualTo("Verifier le titre de page");
            assertThat(step.arguments()).containsExactly("Cours");
        });
    }

    private static String required(String property) {
        String value = System.getProperty(property);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Required test property: " + property);
        return value;
    }
}
