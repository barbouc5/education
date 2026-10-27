package com.scholarmba.ai.robot.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.ollama.OllamaClient;
import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import com.scholarmba.ai.robot.exception.InvalidBusinessScenarioException;
import com.scholarmba.ai.robot.exception.MalformedOllamaResponseException;
import com.scholarmba.ai.robot.exception.OllamaUnavailableException;
import com.scholarmba.ai.robot.exception.RejectedRobotPlanException;
import com.scholarmba.ai.robot.model.RobotScenarioGenerationResult;
import com.scholarmba.ai.robot.model.PublishedRobotSuite;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RobotScenarioGenerationServiceTest {
    private static final java.util.UUID PROJECT_ID =
            java.util.UUID.fromString("00000000-0000-0000-0000-000000000001");

    private OllamaClient ollamaClient;
    private RobotScenarioGenerationService service;
    private ProjectRobotCatalogService catalogService;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        catalogService = mock(ProjectRobotCatalogService.class);
        when(catalogService.loadRequiredForGeneration(PROJECT_ID))
                .thenReturn(RobotTestFixtures.catalogSnapshot());
        RobotPlanValidator validator = new RobotPlanValidator();
        ollamaClient = mock(OllamaClient.class);
        RobotSuitePublisher publisher = mock(RobotSuitePublisher.class);
        when(publisher.publish(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> {
            com.scholarmba.ai.robot.model.GeneratedRobotScenario generated = invocation.getArgument(0);
            return new PublishedRobotSuite(generated.fileName(), "a".repeat(64), generated.robotSource().getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        });
        service = new RobotScenarioGenerationService(
                ollamaClient,
                new RobotScenarioPromptBuilder(objectMapper),
                new RobotPlanParser(objectMapper),
                validator,
                new RobotFileGenerator(validator),
                publisher,
                catalogService
        );
    }

    @Test
    void generatesAValidatedDeterministicScenario() {
        String json = validJson();
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString())).thenReturn(json);

        RobotScenarioGenerationResult first = generate("Afficher la liste des eleves dans EduPilot");
        RobotScenarioGenerationResult second = generate("Afficher la liste des eleves dans EduPilot");

        assertThat(second).isEqualTo(first);
        assertThat(first.plan().steps()).hasSize(3);
        assertThat(first.fileName()).isEqualTo("afficher-les-eleves.robot");
        assertThat(first.published()).isTrue();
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
    void preservesTheExactExpectedTitleFromTheBusinessScenario() {
        String expectedTitle = "Eleves Scholar MBA";
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString())).thenReturn("""
                {"schemaVersion":"1.0","name":"Verifier le titre des eleves","steps":[
                  {"keyword":"Aller a la page EduPilot","arguments":["/eleves"]},
                  {"keyword":"Verifier le titre de page","arguments":["Eleves Scholar MBA"]}
                ]}
                """);

        RobotScenarioGenerationResult result = generate(
                "Ouvrir la page des élèves et vérifier le titre de la page est \"Eleves Scholar MBA\""
        );

        assertThat(result.plan().steps().get(1).arguments()).containsExactly(expectedTitle);
        assertThat(result.robotSource()).contains("Verifier le titre de page    " + expectedTitle);
    }

    @Test
    void normalizesLlmCellSeparatorsInNameWithoutChangingSteps() {
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString())).thenReturn("""
                {"schemaVersion":"1.0","name":"Verifier   le\\ttitre des cours","steps":[
                  {"keyword":"Aller a la page EduPilot","arguments":["/cours"]},
                  {"keyword":"Verifier le titre de page","arguments":["Page inexistante XYZ"]}
                ]}
                """);

        RobotScenarioGenerationResult result = generate(
                "Ouvrir la page des cours et vérifier que le titre Page inexistante XYZ est affiché"
        );

        assertThat(result.plan().name()).isEqualTo("Verifier le titre des cours");
        assertThat(result.plan().steps().get(0).arguments()).containsExactly("/cours");
        assertThat(result.plan().steps().get(1).arguments()).containsExactly("Page inexistante XYZ");
    }

    @Test
    void rejectsClassesAndRegeneratesCoursWhenCoursPageIsExplicitlyRequested() {
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString()))
                .thenReturn("""
                        {"schemaVersion":"1.0","name":"Verifier le titre des cours","steps":[
                          {"keyword":"Aller a la page EduPilot","arguments":["/classes"]},
                          {"keyword":"Verifier le titre de page","arguments":["Page inexistante XYZ"]}
                        ]}
                        """)
                .thenReturn("""
                        {"schemaVersion":"1.0","name":"Verifier le titre des cours","steps":[
                          {"keyword":"Aller a la page EduPilot","arguments":["/cours"]},
                          {"keyword":"Verifier le titre de page","arguments":["Page inexistante XYZ"]}
                        ]}
                        """);

        RobotScenarioGenerationResult result = generate(
                "Ouvrir la page des cours et vérifier que le titre Page inexistante XYZ est affiché"
        );

        assertThat(result.plan().steps().get(0).arguments()).containsExactly("/cours");
        ArgumentCaptor<String> prompts = ArgumentCaptor.forClass(String.class);
        verify(ollamaClient, times(2)).generateJson(prompts.capture());
        assertThat(prompts.getAllValues().get(1))
                .contains("Etape en echec : validation")
                .contains("requiert la route /cours");
    }

    @Test
    void rejectsBlankTooShortAndTooLongScenariosBeforeCallingOllama() {
        for (String scenario : new String[]{null, "   ", "court", "a".repeat(4_001)}) {
            assertThatThrownBy(() -> generate(scenario))
                    .isInstanceOf(InvalidBusinessScenarioException.class);
        }
        verify(ollamaClient, org.mockito.Mockito.never()).generateJson(
                org.mockito.ArgumentMatchers.anyString()
        );
    }

    @Test
    void rejectsMissingCatalogBeforeCallingOllama() {
        when(catalogService.loadRequiredForGeneration(PROJECT_ID))
                .thenThrow(new ProjectRobotCatalogUnavailableException("catalogue absent"));

        assertThatThrownBy(() -> generate("Afficher une page du projet courant"))
                .isInstanceOf(ProjectRobotCatalogUnavailableException.class);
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

        assertThatThrownBy(() -> generate("Afficher le tableau de bord EduPilot"))
                .isSameAs(failure);
    }

    @Test
    void rejectsMalformedJsonWithoutRepairingIt() {
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString()))
                .thenReturn("{json invalide");

        assertThatThrownBy(() -> generate("Afficher la liste des eleves dans EduPilot"))
                .isInstanceOf(MalformedOllamaResponseException.class)
                .cause()
                .isInstanceOf(com.scholarmba.ai.robot.exception.InvalidRobotPlanException.class)
                .hasMessage("Le plan doit contenir un unique objet JSON");
    }

    @Test
    void rejectsAnEmptyOllamaResponse() {
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString())).thenReturn("   ");

        assertThatThrownBy(() -> generate("Afficher la liste des eleves dans EduPilot"))
                .isInstanceOf(MalformedOllamaResponseException.class)
                .cause()
                .isInstanceOf(com.scholarmba.ai.robot.exception.InvalidRobotPlanException.class)
                .hasMessage("Le plan JSON est obligatoire");
    }

    @Test
    void rejectsJsonWithIncorrectPlanProperties() {
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString()))
                .thenReturn("{\"message\":\"OK\"}");

        assertThatThrownBy(() -> generate("Afficher la liste des eleves dans EduPilot"))
                .isInstanceOf(MalformedOllamaResponseException.class)
                .cause()
                .isInstanceOf(com.scholarmba.ai.robot.exception.InvalidRobotPlanException.class)
                .hasMessage("Proprietes invalides dans plan");
    }

    @Test
    void promptContainsASchemaCompatibleExampleAndStrictInstructions() {
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString())).thenReturn(validJson());

        generate("Afficher la liste des eleves dans EduPilot");

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(ollamaClient).generateJson(prompt.capture());
        assertThat(prompt.getValue())
                .contains("schemaVersion est obligatoire et vaut exactement la chaine \"1.0\"")
                .contains("chaque etape est un objet contenant uniquement keyword et arguments")
                .contains("\"keyword\":\"Aller a la page EduPilot\",\"arguments\":[\"/eleves\"]")
                .contains("\"keyword\":\"Verifier le shell EduPilot\",\"arguments\":[]")
                .contains("\"keyword\":\"Verifier le titre de page\",\"arguments\":[\"Eleves Scholar MBA\"]")
                .contains("\"name\":\"Aller a la page EduPilot\"")
                .contains("\"allowedValues\":[\"/dashboard\",\"/eleves\"")
                .contains("aucun double espace")
                .contains("lettres Unicode (accents compris)")
                .contains("les guillemets utilises par le metier")
                .contains("titre visible de la page, pas le titre HTML");
    }

    @Test
    void rejectsAnUnknownKeyword() {
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString())).thenReturn("""
                {"schemaVersion":"1.0","name":"Scenario valide","steps":[
                  {"keyword":"Run Process","arguments":[]}
                ]}
                """);

        assertThatThrownBy(() -> generate("Executer un scenario fonctionnel EduPilot"))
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

        assertThatThrownBy(() -> generate("Afficher une route inconnue dans EduPilot"))
                .isInstanceOf(RejectedRobotPlanException.class)
                .hasRootCauseMessage("Route EduPilot non autorisee : /route-inconnue");
    }

    @Test
    void retriesOnceAndAcceptsACorrectedPlan() {
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString()))
                .thenReturn("""
                        {"schemaVersion":"1.0","name":"Verifier le titre","steps":[
                          {"keyword":"Verifier le titre de page","arguments":["\\\"Eleves Scholar MBA\\\""]}
                        ]}
                        """)
                .thenReturn(validTitleJson());

        RobotScenarioGenerationResult result = generate(
                "Ouvrir la page des élèves et vérifier le titre de la page est \"Eleves Scholar MBA\""
        );

        assertThat(result.plan().steps().get(2).arguments()).containsExactly("Eleves Scholar MBA");
        ArgumentCaptor<String> prompts = ArgumentCaptor.forClass(String.class);
        verify(ollamaClient, times(2)).generateJson(prompts.capture());
        assertThat(prompts.getAllValues().get(1))
                .contains("Une premiere proposition a ete rejetee")
                .contains("Etape en echec : validation")
                .contains("caracteres non autorises");
    }

    @Test
    void retriesMalformedJsonOnceThenAcceptsACorrectedPlan() {
        var initialSnapshot = RobotTestFixtures.catalogSnapshot();
        var changedSnapshot = new com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot(
                initialSnapshot.projectId(), 99, initialSnapshot.profile(),
                initialSnapshot.resources(), initialSnapshot.keywords()
        );
        when(catalogService.loadRequiredForGeneration(PROJECT_ID))
                .thenReturn(initialSnapshot, changedSnapshot);
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString()))
                .thenReturn("{json invalide")
                .thenReturn(validJson());

        RobotScenarioGenerationResult result = generate("Afficher la liste des eleves dans EduPilot");

        assertThat(result.published()).isTrue();
        assertThat(result.configurationVersion()).isEqualTo(initialSnapshot.configurationVersion());
        ArgumentCaptor<String> prompts = ArgumentCaptor.forClass(String.class);
        verify(ollamaClient, times(2)).generateJson(prompts.capture());
        assertThat(prompts.getAllValues().get(1)).contains("Etape en echec : parsing");
        verify(catalogService).loadRequiredForGeneration(PROJECT_ID);
    }

    @Test
    void rejectsAfterExactlyOneCorrectionAttempt() {
        when(ollamaClient.generateJson(org.mockito.ArgumentMatchers.anyString())).thenReturn("""
                {"schemaVersion":"1.0","name":"Scenario valide","steps":[
                  {"keyword":"Mot-cle invente","arguments":[]}
                ]}
                """);

        assertThatThrownBy(() -> generate("Executer un scenario fonctionnel EduPilot"))
                .isInstanceOf(RejectedRobotPlanException.class)
                .hasRootCauseMessage("Mot-cle Robot non autorise : Mot-cle invente");
        verify(ollamaClient, times(2)).generateJson(org.mockito.ArgumentMatchers.anyString());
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

    private RobotScenarioGenerationResult generate(String scenario) {
        return service.generate(scenario, PROJECT_ID);
    }

    private String validTitleJson() {
        return """
                {"schemaVersion":"1.0","name":"Verifier le titre des eleves","steps":[
                  {"keyword":"Aller a la page EduPilot","arguments":["/eleves"]},
                  {"keyword":"Verifier le shell EduPilot","arguments":[]},
                  {"keyword":"Verifier le titre de page","arguments":["Eleves Scholar MBA"]}
                ]}
                """;
    }
}
