package com.scholarmba.ai.robot.specification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.ollama.OllamaClient;
import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import com.scholarmba.ai.robot.service.RobotFileGenerator;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Replays the five real step-34.7 captures offline. Catalog fixture is not V4 admission. */
class CapturedOllamaRobotNameReplayTest {
    @ParameterizedTest @ValueSource(ints = {1, 2, 3, 4, 5})
    void capturedUnderstandingKeepsItsOriginalNameAndAssemblesBothActions(int trial) throws Exception {
        var json = new ObjectMapper();
        com.fasterxml.jackson.databind.JsonNode fixture;
        try (var input = getClass().getResourceAsStream("/ollama/robot-name/trial-" + trial + ".json")) {
            fixture = json.readTree(Objects.requireNonNull(input));
        }
        String raw = fixture.path("response").asText();
        String originalName = json.readTree(raw).path("intent").asText();
        assertThat(originalName).isEqualTo("Ouvrir la page des cours et vérifier que son titre est « Cours »");
        var ollama = mock(OllamaClient.class);
        when(ollama.generateJson(anyString())).thenReturn(raw);
        var catalogs = mock(ProjectRobotCatalogService.class);
        var catalog = RobotTestFixtures.catalogSnapshot();
        when(catalogs.loadRequiredForGeneration(catalog.projectId())).thenReturn(catalog);
        var service = new TestSpecificationAnalysisService(ollama, json, catalogs, new TestSpecificationPromptBuilder(json),
                new BusinessUnderstandingPromptBuilder(json), new BusinessUnderstandingValidator(), new BusinessToRobotMappingService());
        var result = service.analyze(catalog.projectId(), fixture.path("businessRequest").asText());
        assertThat(result.understandingStatus()).isEqualTo("COMPLETE");
        assertThat(result.mappingDiagnosticStatus()).isEqualTo("MAPPED");
        assertThat(result.generationAllowed()).isTrue();
        assertThat(result.robotPlanAssembly().status()).isEqualTo(RobotPlanAssemblyStatus.ASSEMBLED);
        var plan = result.robotPlanAssembly().plan();
        assertThat(plan.name()).isEqualTo(originalName);
        assertThat(plan.steps()).extracting(step -> step.keyword()).containsExactly("Aller a la page EduPilot", "Verifier le titre de page");
        assertThat(plan.steps().get(0).arguments()).containsExactly("/cours");
        assertThat(plan.steps().get(1).arguments()).containsExactly("Cours");
        var generated = new RobotFileGenerator(new RobotPlanValidator()).generate(plan, catalog);
        assertThat(generated.robotSource()).contains("*** Test Cases ***\n" + originalName + "\n");
        assertThat(generated.fileName()).isEqualTo("ouvrir-la-page-des-cours-et-verifier-que-son-titre-est-cours.robot");
        verify(ollama, times(1)).generateJson(anyString());
    }
}
