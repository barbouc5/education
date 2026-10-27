package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.robot.preview.DraftScenarioCreationService.DraftReceipt;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.PROJECT;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DeterministicDraftScenarioControllerTest {
    final DeterministicDraftScenarioCreationService drafts = mock(DeterministicDraftScenarioCreationService.class);
    final UUID previewId = UUID.randomUUID();
    final UUID scenarioId = UUID.randomUUID();
    final UUID versionId = UUID.randomUUID();
    MockMvc mvc;

    @BeforeEach void setup() {
        mvc = MockMvcBuilders.standaloneSetup(new DeterministicDraftScenarioController(drafts))
                .setControllerAdvice(new DeterministicDraftScenarioExceptionHandler()).build();
        when(drafts.create(eq(PROJECT), any())).thenReturn(new DraftReceipt(scenarioId, versionId, 1, "DRAFT"));
    }

    @Test void createsOnlyFromPreviewIdAndBusinessMetadata() throws Exception {
        mvc.perform(post("/api/test-projects/{projectId}/scenarios/from-deterministic-preview", PROJECT)
                        .contentType("application/json")
                        .content("{\"previewId\":\"" + previewId + "\",\"businessName\":\"Test\",\"businessDescription\":\"Description\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scenarioId").value(scenarioId.toString()))
                .andExpect(jsonPath("$.versionId").value(versionId.toString()))
                .andExpect(jsonPath("$.publicationStatus").value("DRAFT"));
        verify(drafts).create(eq(PROJECT), any(DeterministicDraftRequest.class));
    }

    @Test void rejectsClientPlanAndIdentityClaims() throws Exception {
        mvc.perform(post("/api/test-projects/{projectId}/scenarios/from-deterministic-preview", PROJECT)
                        .contentType("application/json")
                        .content("{\"previewId\":\"" + previewId + "\",\"businessName\":\"Test\",\"businessDescription\":\"Description\",\"robotPlan\":{}}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/test-projects/{projectId}/scenarios/from-deterministic-preview", PROJECT)
                        .header("X-User-Id", UUID.randomUUID().toString()).contentType("application/json")
                        .content("{\"previewId\":\"" + previewId + "\",\"businessName\":\"Test\",\"businessDescription\":\"Description\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CLIENT_IDENTITY_FORBIDDEN"));
        verifyNoInteractions(drafts);
    }
}
