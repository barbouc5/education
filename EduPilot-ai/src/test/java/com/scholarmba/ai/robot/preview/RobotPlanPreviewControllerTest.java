package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.security.AdminMutationFilter;
import com.scholarmba.ai.robot.specification.TestSpecificationAnalysisService;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RobotPlanPreviewControllerTest {
    final RobotPlanPreviewService previews = mock(RobotPlanPreviewService.class);
    final DraftScenarioCreationService drafts = mock(DraftScenarioCreationService.class);
    final TestSpecificationAnalysisService analysis = mock(TestSpecificationAnalysisService.class);
    MockMvc mvc;
    String url(String path) { return "/api/test-projects/" + PROJECT + path; }
    String draft() { return "{\"previewId\":\"" + java.util.UUID.randomUUID() + "\",\"businessName\":\"Nom\",\"businessDescription\":\"Description\"}"; }
    @BeforeEach void setup() {
        mvc = MockMvcBuilders.standaloneSetup(new RobotPlanPreviewController(previews, drafts, analysis))
                .setControllerAdvice(new RobotPlanPreviewExceptionHandler()).addFilters(new AdminMutationFilter("test-token")).build();
    }
    @Test void administrativeFilterPreserved() throws Exception {
        mvc.perform(post(url("/scenarios/from-preview")).contentType("application/json").content(draft())).andExpect(status().isUnauthorized());
        verifyNoInteractions(drafts, analysis, previews);
    }
    @Test void deniesActorHeaders() throws Exception {
        mvc.perform(post(url("/scenarios/from-preview")).header(AdminMutationFilter.HEADER, "test-token").header("X-User-Id", "invented")
                .contentType("application/json").content(draft())).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CLIENT_IDENTITY_FORBIDDEN"));
        verifyNoInteractions(drafts, analysis);
    }
    @Test void clientPlanRejected() throws Exception {
        mvc.perform(post(url("/scenarios/from-preview")).header(AdminMutationFilter.HEADER, "test-token")
                .contentType("application/json").content(draft().replace("}", ",\"robotPlan\":{}}"))).andExpect(status().isBadRequest());
        verifyNoInteractions(drafts);
    }
    @Test void disabledMockPreventsModelCall() throws Exception {
        doThrow(new PreviewException(503, "DRAFT_SECURITY_UNAVAILABLE")).when(previews).authorize(PROJECT);
        mvc.perform(post(url("/test-specifications/previews")).header(AdminMutationFilter.HEADER, "test-token")
                .contentType("application/json").content("{\"businessRequest\":\"Ouvrir les eleves\"}"))
                .andExpect(status().isServiceUnavailable()); verifyNoInteractions(analysis);
    }
    @Test void consumptionCallsOnlyDraftService() throws Exception {
        when(drafts.create(eq(PROJECT), any(), eq("Nom"), eq("Description"))).thenReturn(new DraftScenarioCreationService.DraftReceipt(
                java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), 1, "DRAFT"));
        mvc.perform(post(url("/scenarios/from-preview")).header(AdminMutationFilter.HEADER, "test-token").contentType("application/json").content(draft()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.publicationStatus").value("DRAFT")); verifyNoInteractions(analysis, previews);
    }
    @Test void modelTimeoutReturnsUnavailableWithoutPersistingPreviewOrDraft() throws Exception {
        when(analysis.analyzeWithEvidence(eq(PROJECT), anyString())).thenThrow(
                new com.scholarmba.ai.robot.exception.OllamaUnavailableException(
                        com.scholarmba.ai.robot.exception.OllamaUnavailableException.Category.TIMEOUT, "timeout", new java.net.SocketTimeoutException()));
        mvc.perform(post(url("/test-specifications/previews")).header(AdminMutationFilter.HEADER, "test-token")
                .contentType("application/json").content("{\"businessRequest\":\"Ouvrir les eleves\"}"))
                .andExpect(status().isBadGateway()).andExpect(jsonPath("$.code").value("AI_SERVICE_UNAVAILABLE"));
        verify(previews).authorize(PROJECT);
        verify(previews, never()).store(any(), any());
        verifyNoInteractions(drafts);
    }
    @Test void invalidModelResponseReturnsInvalidWithoutPersistingPreviewOrDraft() throws Exception {
        when(analysis.analyzeWithEvidence(eq(PROJECT), anyString())).thenThrow(
                new com.scholarmba.ai.robot.exception.MalformedOllamaResponseException("invalid"));
        mvc.perform(post(url("/test-specifications/previews")).header(AdminMutationFilter.HEADER, "test-token")
                .contentType("application/json").content("{\"businessRequest\":\"Ouvrir les eleves\"}"))
                .andExpect(status().isBadGateway()).andExpect(jsonPath("$.code").value("AI_RESPONSE_INVALID"));
        verify(previews).authorize(PROJECT);
        verify(previews, never()).store(any(), any());
        verifyNoInteractions(drafts);
    }

}
