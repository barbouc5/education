package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.security.AdminMutationFilter;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class DeterministicDraftVersionControllerTest {
    private final UUID project = UUID.randomUUID(), scenario = UUID.randomUUID(), preview = UUID.randomUUID(), base = UUID.randomUUID();
    private final DeterministicDraftVersionCreationService service = mock(DeterministicDraftVersionCreationService.class);
    private MockMvc mvc;

    @BeforeEach void setup() {
        mvc = mvc(new AdminMutationFilter("fixture-token"));
        when(service.create(eq(project), eq(scenario), any())).thenReturn(
                new DraftScenarioCreationService.DraftReceipt(scenario, UUID.randomUUID(), 2, "DRAFT"));
    }
    private MockMvc mvc(AdminMutationFilter filter) {
        return MockMvcBuilders.standaloneSetup(new DeterministicDraftVersionController(service))
                .setControllerAdvice(new DeterministicDraftScenarioExceptionHandler()).addFilter(filter).build();
    }
    private String url() { return "/api/test-projects/" + project + "/scenarios/" + scenario + "/versions/from-deterministic-preview"; }
    private String body() { return "{\"previewId\":\"" + preview + "\",\"baseVersionId\":\"" + base + "\",\"businessDescription\":\"V2\"}"; }

    @Test void createsDraftReceiptWithDedicatedContract() throws Exception {
        mvc.perform(post(url()).header(AdminMutationFilter.HEADER, "fixture-token").contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.scenarioId").value(scenario.toString()))
                .andExpect(jsonPath("$.versionNumber").value(2)).andExpect(jsonPath("$.publicationStatus").value("DRAFT"));
        verify(service).create(project, scenario, new DeterministicVersionDraftRequest(preview, base, "V2"));
    }
    @ParameterizedTest @ValueSource(strings = {"actorId", "role", "robotPlan", "catalogConfigurationVersion", "businessName", "source", "unexpected"})
    void unknownFieldsAreRejected(String field) throws Exception {
        mvc.perform(post(url()).header(AdminMutationFilter.HEADER, "fixture-token").contentType(MediaType.APPLICATION_JSON)
                        .content(body().replace("}", ",\"" + field + "\":\"forbidden\"}")))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
    @ParameterizedTest @ValueSource(strings = {"{}", "{\"previewId\":\"bad\"}", "{\"businessDescription\":\" \"}"})
    void invalidMetadataNeverCallsService(String body) throws Exception {
        mvc.perform(post(url()).header(AdminMutationFilter.HEADER, "fixture-token").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
    @ParameterizedTest @ValueSource(strings = {"X-Actor-Id", "X-User-Id", "X-Permissions", "X-Role"})
    void identityHeadersAreRejected(String header) throws Exception {
        mvc.perform(post(url()).header(AdminMutationFilter.HEADER, "fixture-token").header(header, "forbidden")
                        .contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CLIENT_IDENTITY_FORBIDDEN"));
        verifyNoInteractions(service);
    }
    @Test void normalProfilesRequireAdminTokenAndPermissionRefusalRemains403() throws Exception {
        mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(body())).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
        when(service.create(any(), any(), any())).thenThrow(new PreviewException(403, "PROJECT_PERMISSION_DENIED"));
        mvc.perform(post(url()).header(AdminMutationFilter.HEADER, "fixture-token").contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PROJECT_PERMISSION_DENIED"));
    }
    @Test void localBypassIsExactAndDoesNotOpenPublicationOrOtherWrites() throws Exception {
        var env = new MockEnvironment().withProperty("edupilot.security.local-mock.enabled", "true");
        env.setActiveProfiles("local");
        var local = mvc(new AdminMutationFilter("", env));
        local.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(body())).andExpect(status().isOk());
        local.perform(put(url()).contentType(MediaType.APPLICATION_JSON).content(body())).andExpect(status().isServiceUnavailable());
        local.perform(post(url() + "/extra").contentType(MediaType.APPLICATION_JSON).content(body())).andExpect(status().isServiceUnavailable());
        local.perform(post("/api/test-projects/" + project + "/scenarios/" + scenario + "/versions/" + base + "/publish"))
                .andExpect(status().isServiceUnavailable());
        env.setActiveProfiles("prod");
        mvc(new AdminMutationFilter("fixture-token", env)).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isUnauthorized());
    }
}
