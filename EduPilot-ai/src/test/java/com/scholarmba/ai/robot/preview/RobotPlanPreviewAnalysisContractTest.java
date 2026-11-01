package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.ollama.OllamaClient;
import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.catalog.certification.CertificationRepository;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import com.scholarmba.ai.robot.exception.*;
import com.scholarmba.ai.robot.specification.*;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.time.*;
import java.util.*;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real analysis/mapping/assembly pipeline, mocked AI and persistence. No external calls. */
class RobotPlanPreviewAnalysisContractTest {
    final ObjectMapper json = new ObjectMapper().findAndRegisterModules()
            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    final OllamaClient ollama = mock(OllamaClient.class);
    final ProjectRobotCatalogService catalogs = mock(ProjectRobotCatalogService.class);
    final PreviewValidationService validation = mock(PreviewValidationService.class);
    final RobotPlanPreviewRepository repository = mock(RobotPlanPreviewRepository.class);
    final ProjectAuthorizationService permissions = mock(ProjectAuthorizationService.class);
    final CertificationRepository certifications = mock(CertificationRepository.class);
    final DraftScenarioCreationService drafts = mock(DraftScenarioCreationService.class);
    RobotPlanPreviewService store;
    MockMvc mvc;

    @BeforeEach void setup() throws Exception {
        when(catalogs.loadRequiredForGeneration(PROJECT)).thenReturn(CATALOG);
        when(validation.catalog(PROJECT)).thenReturn(CATALOG);
        when(certifications.findLatest(PROJECT, CATALOG.configurationVersion())).thenReturn(Optional.of(
                new CertificationRepository.StoredCertification(PROJECT, CATALOG.configurationVersion(), "b".repeat(64),
                        "nonce", "{}", Instant.now(), Instant.now().plusSeconds(900), "a".repeat(64))));
        var pipeline = new TestSpecificationAnalysisService(ollama, json, catalogs, new TestSpecificationPromptBuilder(json),
                new BusinessUnderstandingPromptBuilder(json), new BusinessUnderstandingValidator(), new BusinessToRobotMappingService(),
                new DeterministicRobotPlanAssembler(new RobotCapabilityRegistry(), new RobotPlanValidator()), null, false, 6);
        store = new RobotPlanPreviewService(() -> ACTOR, permissions, validation, repository, certifications, CODEC, Duration.ofMinutes(10));
        mvc = MockMvcBuilders.standaloneSetup(new RobotPlanPreviewController(store, drafts, pipeline))
                .setMessageConverters(new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(json))
                .setControllerAdvice(new RobotPlanPreviewExceptionHandler()).addFilters(new AdminMutationFilter("test-token")).build();
        when(ollama.generateJson(anyString())).thenReturn(json.writeValueAsString(UNDERSTANDING));
    }

    String postPreview(int expectedStatus) throws Exception {
        return mvc.perform(post("/api/test-projects/" + PROJECT + "/test-specifications/previews")
                .header(AdminMutationFilter.HEADER, "test-token").contentType("application/json")
                .content(json.writeValueAsString(Map.of("businessRequest", REQUEST))))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test void success201KeepsOldFieldsAndExactlyNineAnalysisFieldsFromPersistedEvidence() throws Exception {
        var response = mvc.perform(post("/api/test-projects/" + PROJECT + "/test-specifications/previews")
                .header(AdminMutationFilter.HEADER, "test-token").contentType("application/json")
                .content(json.writeValueAsString(Map.of("businessRequest", REQUEST))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        var body = json.readTree(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(body.size()).isEqualTo(4);
        var capture = ArgumentCaptor.forClass(PreviewEvidence.class);
        verify(repository).insert(capture.capture(), anyString(), anyString());
        var evidence = capture.getValue();
        assertThat(body.path("previewId").asText()).isEqualTo(evidence.id().toString());
        assertThat(Instant.parse(body.path("expiresAt").asText())).isEqualTo(evidence.expiresAt());
        assertThat(body.path("robotPlanAssembly")).isEqualTo(json.readTree(json.writeValueAsString(evidence.assembly())));
        assertThat(body.path("analysis").path("understanding")).isEqualTo(json.valueToTree(evidence.understanding()));
        assertThat(body.path("analysis").size()).isEqualTo(9);
        assertThat(body.path("analysis").path("generationAllowed").asBoolean()).isTrue();
        assertThat(body.path("analysis").path("mappingDiagnostics").get(0).path("keywordName").asText())
                .isEqualTo(evidence.assembly().plan().steps().getFirst().keyword());
        verify(ollama, times(1)).generateJson(anyString()); verifyNoMoreInteractions(ollama); verifyNoInteractions(drafts);
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void refused409RetainsBusinessMappingAndAssemblyDiagnosticsWithNoWrites(boolean incomplete) throws Exception {
        var understanding = incomplete
                ? new BusinessTestUnderstanding("Test", List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of())
                : new BusinessTestUnderstanding("Consulter les élèves", List.of(), List.of(new BusinessTestUnderstanding.BusinessStep(
                        "Effectuer une action non cataloguée", List.of(), "Le résultat est visible")), List.of(), List.of("Le résultat est visible"),
                        List.of(), List.of(), List.of(), List.of());
        when(ollama.generateJson(anyString())).thenReturn(json.writeValueAsString(understanding));
        var result = mvc.perform(post("/api/test-projects/" + PROJECT + "/test-specifications/previews")
                .header(AdminMutationFilter.HEADER, "test-token").contentType("application/json")
                .content(json.writeValueAsString(Map.of("businessRequest", REQUEST))))
                .andExpect(status().isConflict()).andReturn().getResponse();
        var body = json.readTree(result.getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(body.path("code").asText()).isEqualTo("PREVIEW_NOT_ASSEMBLED");
        assertThat(body.path("message").asText()).isEqualTo("Operation preview/DRAFT refusee");
        assertThat(body.has("previewId")).isFalse(); assertThat(body.has("expiresAt")).isFalse();
        assertThat(body.path("robotPlanAssembly").path("status").asText()).isEqualTo("NOT_ASSEMBLED");
        assertThat(body.path("robotPlanAssembly").path("plan").isNull()).isTrue();
        assertThat(body.path("robotPlanAssembly").path("traces").size()).isZero();
        assertThat(body.path("robotPlanAssembly").path("diagnostics").get(0).path("code").asText())
                .isEqualTo(incomplete ? "UNDERSTANDING_NOT_COMPLETE" : "MAPPING_NOT_COMPLETE");
        var a = body.path("analysis");
        assertThat(a.size()).isEqualTo(9); assertThat(a.path("generationAllowed").asBoolean()).isFalse();
        assertThat(a.path("understanding")).isEqualTo(json.valueToTree(understanding));
        assertThat(a.path("understandingStatus").asText()).isEqualTo(incomplete ? "INCOMPLETE" : "COMPLETE");
        assertThat(a.path("mappingDiagnosticStatus").asText()).isEqualTo(incomplete ? "NOT_EVALUATED" : "CAPABILITY_MISSING");
        assertThat(a.path("issues").size()).isPositive();
        if (!incomplete) assertThat(a.path("mappingDiagnostics").get(0).path("status").asText()).isEqualTo("CAPABILITY_MISSING");
        verify(ollama, times(1)).generateJson(anyString()); verifyNoMoreInteractions(ollama);
        verifyNoInteractions(repository, validation, certifications, drafts);
    }

    @Test void permissionRefusedBeforeModelKeepsGeneric403() throws Exception {
        doThrow(new PreviewException(403, "PROJECT_PERMISSION_DENIED")).when(permissions).require(any(), eq(PROJECT), any());
        var body = json.readTree(postPreview(403));
        assertThat(body.path("code").asText()).isEqualTo("PROJECT_PERMISSION_DENIED"); assertThat(body.size()).isEqualTo(2);
        verifyNoInteractions(ollama, repository, drafts);
    }

    @Test void v4RefusedBeforeModelKeepsGenericCatalogContract() throws Exception {
        when(catalogs.loadRequiredForGeneration(PROJECT)).thenThrow(new ProjectRobotCatalogUnavailableException("expired", "CATALOG_CERTIFICATION_EXPIRED"));
        var body = json.readTree(postPreview(409));
        assertThat(body.path("code").asText()).isEqualTo("PROJECT_ROBOT_CATALOG_UNAVAILABLE");
        assertThat(body.path("catalogEligibilityStatus").asText()).isEqualTo("CATALOG_CERTIFICATION_EXPIRED");
        assertThat(body.has("analysis")).isFalse(); verifyNoInteractions(ollama, repository, drafts);
    }

    @Test void v4ExpiredDuringModelCallDoesNotReturnSuccessfulAnalysisOrWrite() throws Exception {
        when(validation.catalog(PROJECT)).thenThrow(new ProjectRobotCatalogUnavailableException("expired", "CATALOG_CERTIFICATION_EXPIRED"));
        var body = json.readTree(postPreview(409));
        assertThat(body.path("catalogEligibilityStatus").asText()).isEqualTo("CATALOG_CERTIFICATION_EXPIRED");
        assertThat(body.has("analysis")).isFalse(); assertThat(body.has("previewId")).isFalse();
        verify(ollama).generateJson(anyString()); verifyNoInteractions(repository, drafts);
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void aiFailuresKeepGeneric502(boolean unavailable) throws Exception {
        if (unavailable) when(ollama.generateJson(anyString())).thenThrow(new OllamaUnavailableException("offline", null));
        else when(ollama.generateJson(anyString())).thenReturn("not json");
        var body = json.readTree(postPreview(502));
        assertThat(body.path("code").asText()).isEqualTo(unavailable ? "AI_SERVICE_UNAVAILABLE" : "AI_RESPONSE_INVALID");
        assertThat(body.size()).isEqualTo(2); verify(ollama).generateJson(anyString()); verifyNoInteractions(repository, drafts);
    }

    @ParameterizedTest @ValueSource(strings = {"\nExplication supplémentaire.", "\n{\"extra\":true}"})
    void trailingModelOutputReturns502WithoutPersistingPreviewOrDraft(String suffix) throws Exception {
        when(ollama.generateJson(anyString())).thenReturn(json.writeValueAsString(UNDERSTANDING) + suffix);

        var body = json.readTree(postPreview(502));

        assertThat(body.path("code").asText()).isEqualTo("AI_RESPONSE_INVALID");
        verify(ollama, times(1)).generateJson(anyString());
        verifyNoInteractions(repository, drafts, validation, certifications);
    }

    @Test void omittedExplicitTitleReturnsDiagnostic409WithoutPersistingPreviewOrDraft() throws Exception {
        String raw;
        try (var input = getClass().getResourceAsStream("/ollama/gemma2-course-title-omission.json")) {
            raw = new String(java.util.Objects.requireNonNull(input).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        when(ollama.generateJson(anyString())).thenReturn(raw);
        var response = mvc.perform(post("/api/test-projects/" + PROJECT + "/test-specifications/previews")
                .header(AdminMutationFilter.HEADER, "test-token").contentType("application/json")
                .content(json.writeValueAsString(Map.of("businessRequest",
                        "Ouvrir la page des cours et vérifier que son titre est Cours."))))
                .andExpect(status().isConflict()).andReturn().getResponse();
        assertThat(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).contains("BUSINESS_REQUIREMENT_OMITTED");
        verifyNoInteractions(repository, drafts, validation, certifications);
        verify(ollama, times(1)).generateJson(anyString());
    }

    @Test void genericProofRefusalIsNotPromotedToDiagnosticError() throws Exception {
        doThrow(new PreviewException(409, "PREVIEW_NOT_ASSEMBLED")).when(validation).validate(any(), any());
        var body = json.readTree(postPreview(409));
        assertThat(body.size()).isEqualTo(2); assertThat(body.path("code").asText()).isEqualTo("PREVIEW_NOT_ASSEMBLED");
        verifyNoInteractions(repository, drafts);
    }

    @Test void inconsistentAnalysisKeepsGenericRefusalWithoutWrites() throws Exception {
        var response = new TestSpecificationResponse(PROJECT, CATALOG.configurationVersion(), null, List.of(), List.of(), false,
                "COMPLETE", "MAPPED", List.of(), List.of(), false, 0, List.of(), 0, "MAPPED", List.of(), ASSEMBLY);
        assertThatThrownBy(() -> store.store(PROJECT, new TestSpecificationAnalysisService.AnalysisEvidence(response, REQUEST, UNDERSTANDING, VALIDATION, CATALOG)))
                .isExactlyInstanceOf(PreviewException.class).hasMessage("PREVIEW_NOT_ASSEMBLED");
        verifyNoInteractions(repository, validation, ollama, drafts);
    }

    @ParameterizedTest @ValueSource(strings = {"project", "catalogVersion", "validationStatus", "noAssembly", "noUnderstanding", "noCatalog"})
    void inconsistentRefusalContextKeepsGenericContract(String anomaly) {
        var refused = RobotPlanAssemblyResult.refused(PROJECT, CATALOG.configurationVersion(), "registry", "rules", List.of());
        var response = new TestSpecificationResponse(anomaly.equals("project") ? UUID.randomUUID() : PROJECT,
                anomaly.equals("catalogVersion") ? 99 : CATALOG.configurationVersion(), null, List.of(), List.of(), false,
                anomaly.equals("validationStatus") ? "INCOMPLETE" : VALIDATION.status(), "BLOCKED", List.of(), List.of(), false,
                0, List.of(), 0, "NOT_EVALUATED", List.of(), anomaly.equals("noAssembly") ? null : refused);
        assertThatThrownBy(() -> store.store(PROJECT, new TestSpecificationAnalysisService.AnalysisEvidence(response, REQUEST,
                anomaly.equals("noUnderstanding") ? null : UNDERSTANDING, VALIDATION, anomaly.equals("noCatalog") ? null : CATALOG)))
                .isExactlyInstanceOf(PreviewException.class).hasMessage("PREVIEW_NOT_ASSEMBLED");
        verifyNoInteractions(repository, validation, ollama, drafts);
    }

    @Test void legacyReceiptConstructorAndSerializationStayAvailable() throws Exception {
        var receipt = new RobotPlanPreviewService.PreviewReceipt(UUID.randomUUID(), Instant.now(), ASSEMBLY);
        assertThat(json.readTree(json.writeValueAsString(receipt)).size()).isEqualTo(3);
    }

    @Test void allNineAnalysisFieldsAreProjectedWithoutReconstruction() {
        var issues = List.of(new TestSpecificationIssue("ISSUE", "intent", "Préciser", true));
        var response = new TestSpecificationResponse(PROJECT, CATALOG.configurationVersion(), null, List.of(), issues, false,
                "INCOMPLETE", "BLOCKED", List.of("Quelle page ?"), List.of("rule-1"), false, 0, List.of(), 0,
                "NOT_EVALUATED", List.of(), ASSEMBLY);
        var result = RobotPlanPreviewAnalysis.from(new TestSpecificationAnalysisService.AnalysisEvidence(
                response, REQUEST, UNDERSTANDING, VALIDATION, CATALOG));
        assertThat(result.understanding()).isSameAs(UNDERSTANDING);
        assertThat(result.understandingStatus()).isEqualTo(response.understandingStatus());
        assertThat(result.mappingStatus()).isEqualTo(response.mappingStatus());
        assertThat(result.mappingDiagnosticStatus()).isEqualTo(response.mappingDiagnosticStatus());
        assertThat(result.generationAllowed()).isEqualTo(response.generationAllowed());
        assertThat(result.issues()).isSameAs(response.issues());
        assertThat(result.clarificationQuestions()).isSameAs(response.clarificationQuestions());
        assertThat(result.mappingRuleIds()).isSameAs(response.mappingRuleIds());
        assertThat(result.mappingDiagnostics()).isSameAs(response.mappingDiagnostics());
        verifyNoInteractions(ollama, repository, drafts);
    }
}
