package com.scholarmba.ai.robot.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.ollama.OllamaClient;
import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.catalog.RobotKeywordCatalogService;
import com.scholarmba.ai.robot.exception.InvalidBusinessScenarioException;
import com.scholarmba.ai.robot.exception.MalformedOllamaResponseException;
import com.scholarmba.ai.robot.exception.OllamaUnavailableException;
import com.scholarmba.ai.robot.exception.RejectedRobotPlanException;
import com.scholarmba.ai.robot.model.RobotScenarioGenerationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RobotScenarioGenerationServiceTest {

    private OllamaClient ollamaClient;
    private RobotScenarioGenerationService service;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        RobotKeywordCatalogService catalogService = RobotTestFixtures.catalogService();
        RobotPlanValidator validator = new RobotPlanValidator(catalogService);
        ollamaClient = mock(OllamaClient.class);
        service = new RobotScenarioGenerationService(
                ollamaClient,
                new RobotScenarioPromptBuilder(catalogService, objectMapper),
                new RobotPlanParser(objectMapper),
                validator,
                new RobotFileGenerator(validator)
        );
    }

    @Test
    void generatesAValidatedDeterministicScenario() {
        String json = validJson();
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString())).thenReturn(json);

        RobotScenarioGenerationResult first = service.generate("Afficher la liste des eleves dans EduPilot");
        RobotScenarioGenerationResult second = service.generate("Afficher la liste des eleves dans EduPilot");

        assertThat(second).isEqualTo(first);
        assertThat(first.plan().steps()).hasSize(3);
        assertThat(first.fileName()).isEqualTo("afficher-les-eleves.robot");
        assertThat(first.robotSource()).isEqualTo("""
                *** Settings ***
                Resource    ../resources/common.robot
                Test Setup    Ouvrir le navigateur
                Test Teardown    Fermer le navigateur avec diagnostic

                *** Test Cases ***
                Afficher les eleves
                    Aller a la page EduPilot    /eleves
                    Verifier le shell EduPilot
                    Verifier le titre de page    Eleves
                """);

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(ollamaClient, org.mockito.Mockito.times(2)).generateJson(prompt.capture());
        assertThat(prompt.getValue())
                .contains("Aller a la page EduPilot", "Verifier le shell EduPilot")
                .contains("/eleves", "uniquement avec un objet JSON valide")
                .doesNotContain("code Robot Framework.\n*** Settings ***");
    }

    @Test
    void rejectsBlankTooShortAndTooLongScenariosBeforeCallingOllama() {
        for (String scenario : new String[]{null, "   ", "court", "a".repeat(4_001)}) {
            assertThatThrownBy(() -> service.generate(scenario))
                    .isInstanceOf(InvalidBusinessScenarioException.class);
        }
        verify(ollamaClient, org.mockito.Mockito.never()).generateJson(
                org.mockito.ArgumentMatchers.anyString()
        );
    }

    @Test
    void exposesOllamaUnavailabilityAsAnExplicitError() {
        OllamaUnavailableException failure = new OllamaUnavailableException(
                "Ollama est indisponible", new RuntimeException("connexion refusee")
        );
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString())).thenThrow(failure);

        assertThatThrownBy(() -> service.generate("Afficher le tableau de bord EduPilot"))
                .isSameAs(failure);
    }

    @Test
    void rejectsMalformedJsonWithoutRepairingIt() {
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString()))
                .thenReturn("{json invalide");

        assertThatThrownBy(() -> service.generate("Afficher la liste des eleves dans EduPilot"))
                .isInstanceOf(MalformedOllamaResponseException.class)
                .cause()
                .isInstanceOf(com.scholarmba.ai.robot.exception.InvalidRobotPlanException.class)
                .hasMessage("Le plan doit contenir un unique objet JSON");
    }

    @Test
    void rejectsAnEmptyOllamaResponse() {
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString())).thenReturn("   ");

        assertThatThrownBy(() -> service.generate("Afficher la liste des eleves dans EduPilot"))
                .isInstanceOf(MalformedOllamaResponseException.class)
                .cause()
                .isInstanceOf(com.scholarmba.ai.robot.exception.InvalidRobotPlanException.class)
                .hasMessage("Le plan JSON est obligatoire");
    }

    @Test
    void rejectsJsonWithIncorrectPlanProperties() {
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString()))
                .thenReturn("{\"message\":\"OK\"}");

        assertThatThrownBy(() -> service.generate("Afficher la liste des eleves dans EduPilot"))
                .isInstanceOf(MalformedOllamaResponseException.class)
                .cause()
                .isInstanceOf(com.scholarmba.ai.robot.exception.InvalidRobotPlanException.class)
                .hasMessage("Proprietes invalides dans plan");
    }

    @Test
    void promptContainsASchemaCompatibleExampleAndStrictInstructions() {
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString())).thenReturn(validJson());

        service.generate("Afficher la liste des eleves dans EduPilot");

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(ollamaClient).generateJson(prompt.capture());
        assertThat(prompt.getValue())
                .contains("schemaVersion est obligatoire et vaut exactement la chaine \"1.0\"")
                .contains("chaque etape est un objet contenant uniquement keyword et arguments")
                .contains("\"keyword\":\"Aller a la page EduPilot\",\"arguments\":[\"/eleves\"]")
                .contains("\"keyword\":\"Verifier le shell EduPilot\",\"arguments\":[]")
                .contains("\"keyword\":\"Verifier le titre de page\",\"arguments\":[\"Élèves\"]")
                .contains("\"name\":\"Aller a la page EduPilot\"")
                .contains("\"allowedValues\":[\"/dashboard\",\"/eleves\"");
    }

    @Test
    void rejectsAnUnknownKeyword() {
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString())).thenReturn("""
                {"schemaVersion":"1.0","name":"Scenario valide","steps":[
                  {"keyword":"Run Process","arguments":[]}
                ]}
                """);

        assertThatThrownBy(() -> service.generate("Executer un scenario fonctionnel EduPilot"))
                .isInstanceOf(RejectedRobotPlanException.class)
                .hasRootCauseMessage("Mot-cle Robot non autorise : Run Process");
    }

    @Test
    void rejectsAnInvalidArgument() {
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString())).thenReturn("""
                {"schemaVersion":"1.0","name":"Scenario valide","steps":[
                  {"keyword":"Aller a la page EduPilot","arguments":["/route-inconnue"]}
                ]}
                """);

        assertThatThrownBy(() -> service.generate("Afficher une route inconnue dans EduPilot"))
                .isInstanceOf(RejectedRobotPlanException.class)
                .hasRootCauseMessage("Route EduPilot non autorisee : /route-inconnue");
    }

    private String validJson() {
        return """
                {"schemaVersion":"1.0","name":"Afficher les eleves","steps":[
                  {"keyword":"Aller a la page EduPilot","arguments":["/eleves"]},
                  {"keyword":"Verifier le shell EduPilot","arguments":[]},
                  {"keyword":"Verifier le titre de page","arguments":["Eleves"]}
                ]}
                """;
    }
}
