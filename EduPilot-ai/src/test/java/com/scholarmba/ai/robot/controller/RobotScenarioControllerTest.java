package com.scholarmba.ai.robot.controller;

import com.scholarmba.ai.robot.exception.InvalidBusinessScenarioException;
import com.scholarmba.ai.robot.exception.MalformedOllamaResponseException;
import com.scholarmba.ai.robot.exception.OllamaUnavailableException;
import com.scholarmba.ai.robot.exception.RejectedRobotPlanException;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotScenarioGenerationResult;
import com.scholarmba.ai.robot.model.RobotStep;
import com.scholarmba.ai.robot.service.RobotScenarioGenerationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RobotScenarioControllerTest {

    private static final String ENDPOINT = "/api/robot-scenarios/generate";

    private RobotScenarioGenerationService generationService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        generationService = mock(RobotScenarioGenerationService.class);
        mockMvc = MockMvcBuilders
                .standaloneSetup(new RobotScenarioController(generationService))
                .setControllerAdvice(new RobotScenarioExceptionHandler())
                .build();
    }

    @Test
    void returnsValidatedPlanAndGeneratedRobotSource() throws Exception {
        RobotPlan plan = new RobotPlan("1.0", "Afficher les eleves", List.of(
                new RobotStep("Aller a la page EduPilot", List.of("/eleves")),
                new RobotStep("Verifier le shell EduPilot", List.of())
        ));
        when(generationService.generate("Ouvrir la page des eleves et verifier son titre"))
                .thenReturn(new RobotScenarioGenerationResult(
                        plan,
                        "afficher-les-eleves.robot",
                        "*** Settings ***\nResource    ../resources/common.robot\n"
                ));

        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scenario":"Ouvrir la page des eleves et verifier son titre"}
                                """))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.schemaVersion").value("1.0"))
                .andExpect(jsonPath("$.plan.schemaVersion").value("1.0"))
                .andExpect(jsonPath("$.plan.name").value("Afficher les eleves"))
                .andExpect(jsonPath("$.plan.steps[0].keyword").value("Aller a la page EduPilot"))
                .andExpect(jsonPath("$.fileName").value("afficher-les-eleves.robot"))
                .andExpect(jsonPath("$.robotSource").value(
                        "*** Settings ***\nResource    ../resources/common.robot\n"
                ));
    }

    @Test
    void rejectsAnAbsentScenario() throws Exception {
        rejectInvalidScenario(null, "{}");
    }

    @Test
    void rejectsABlankScenario() throws Exception {
        rejectInvalidScenario("   ", "{\"scenario\":\"   \"}");
    }

    @Test
    void rejectsATooShortScenario() throws Exception {
        rejectInvalidScenario("court", "{\"scenario\":\"court\"}");
    }

    @Test
    void rejectsATooLongScenario() throws Exception {
        String scenario = "a".repeat(4_001);
        rejectInvalidScenario(scenario, "{\"scenario\":\"" + scenario + "\"}");
    }

    @Test
    void rejectsAnUnknownJsonField() throws Exception {
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenario\":\"Scenario metier valide\",\"prompt\":\"secret\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_JSON"))
                .andExpect(jsonPath("$.message").value("Le corps JSON est invalide"));
    }

    @Test
    void rejectsMalformedHttpJson() throws Exception {
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenario\":"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_JSON"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"rejected", "unavailable", "malformed"})
    void mapsGenerationFailuresWithoutLeakingTechnicalDetails(String failure) throws Exception {
        RuntimeException exception = switch (failure) {
            case "rejected" -> new RejectedRobotPlanException("detail validateur", new RuntimeException());
            case "unavailable" -> new OllamaUnavailableException("url privee", new RuntimeException());
            case "malformed" -> new MalformedOllamaResponseException("reponse LLM brute et sensible");
            default -> throw new IllegalArgumentException();
        };
        when(generationService.generate("Scenario metier suffisamment long")).thenThrow(exception);

        int expectedStatus = "rejected".equals(failure) ? 422 : 502;
        String expectedCode = switch (failure) {
            case "rejected" -> "ROBOT_PLAN_REJECTED";
            case "unavailable" -> "AI_SERVICE_UNAVAILABLE";
            case "malformed" -> "AI_RESPONSE_INVALID";
            default -> throw new IllegalArgumentException();
        };
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scenario\":\"Scenario metier suffisamment long\"}"))
                .andExpect(status().is(expectedStatus))
                .andExpect(jsonPath("$.code").value(expectedCode))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString(exception.getMessage())
                )));
    }

    private void rejectInvalidScenario(String scenario, String json) throws Exception {
        when(generationService.generate(scenario))
                .thenThrow(new InvalidBusinessScenarioException("detail interne"));

        mockMvc.perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SCENARIO"))
                .andExpect(jsonPath("$.message").value("Le scenario fourni est invalide"));
    }
}
