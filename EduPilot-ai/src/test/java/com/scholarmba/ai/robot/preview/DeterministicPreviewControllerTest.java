package com.scholarmba.ai.robot.preview;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.ASSEMBLY;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.PROJECT;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DeterministicPreviewControllerTest {
    final DeterministicPreviewService previews = mock(DeterministicPreviewService.class);
    MockMvc mvc;

    @BeforeEach void setup() {
        mvc = MockMvcBuilders.standaloneSetup(new DeterministicPreviewController(previews))
                .setControllerAdvice(new DeterministicPreviewExceptionHandler()).build();
        when(previews.create(org.mockito.ArgumentMatchers.eq(PROJECT), any())).thenReturn(
                new DeterministicPreviewService.PreviewReceipt(UUID.randomUUID(), Instant.now().plusSeconds(600),
                        PROJECT, "DETERMINISTIC", new DeterministicPreviewService.ValidationResult("VALID", List.of()),
                        ASSEMBLY, ASSEMBLY.diagnostics()));
    }

    @Test void acceptsOnlyBusinessStructuredFieldsAndReturnsDeterministicReceipt() throws Exception {
        mvc.perform(post("/api/test-projects/{projectId}/deterministic-previews", PROJECT)
                        .contentType("application/json")
                        .content("""
                                {"name":"Test","businessDescription":"Description","steps":[
                                  {"capability":"SHELL_VERIFICATION","parameters":{}}
                                ]}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.projectId").value(PROJECT.toString()))
                .andExpect(jsonPath("$.generationMode").value("DETERMINISTIC"))
                .andExpect(jsonPath("$.validation.status").value("VALID"));
        verify(previews).create(org.mockito.ArgumentMatchers.eq(PROJECT), any(DeterministicPreviewRequest.class));
    }

    @Test void rejectsRobotPlanAndIdentityClaimsFromClient() throws Exception {
        mvc.perform(post("/api/test-projects/{projectId}/deterministic-previews", PROJECT)
                        .contentType("application/json")
                        .content("""
                                {"name":"Test","steps":[{"capability":"SHELL_VERIFICATION","parameters":{}}],
                                 "robotPlan":{"steps":[]}}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CLIENT_FIELD_FORBIDDEN"));
        mvc.perform(post("/api/test-projects/{projectId}/deterministic-previews", PROJECT)
                        .header("X-User-Id", UUID.randomUUID().toString()).contentType("application/json")
                        .content("{\"name\":\"Test\",\"steps\":[{\"capability\":\"SHELL_VERIFICATION\",\"parameters\":{}}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CLIENT_IDENTITY_FORBIDDEN"));
        verifyNoInteractions(previews);
    }

    @Test void returnsStableBadRequestForOutOfRangeStepCount() throws Exception {
        mvc.perform(post("/api/test-projects/{projectId}/deterministic-previews", PROJECT)
                        .contentType("application/json")
                        .content("{\"name\":\"Test\",\"steps\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("DETERMINISTIC_PREVIEW_REQUEST_INVALID"));
        verifyNoInteractions(previews);
    }
}
