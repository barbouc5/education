package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.security.AdminMutationFilter;
import com.scholarmba.ai.robot.exception.InvalidRobotPlanException;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class StructuredScenarioVersionControllerTest {
    final UUID project=UUID.randomUUID(),scenario=UUID.randomUUID(),version=UUID.randomUUID();
    final StructuredScenarioVersionService service=mock(StructuredScenarioVersionService.class);
    MockMvc mvc;
    String url() { return "/api/test-projects/"+project+"/scenarios/"+scenario+"/versions/"+version; }
    String body() { return "{\"editToken\":\""+"a".repeat(64)+"\",\"idempotencyKey\":\"dedicated-request\"}"; }
    @BeforeEach void setup() {
        mvc=MockMvcBuilders.standaloneSetup(new StructuredScenarioVersionController(service))
                .setControllerAdvice(new StructuredScenarioVersionExceptionHandler()).addFilter(new AdminMutationFilter("fixture-only")).build();
    }
    @Test void deriveReturns201AndScopedReceipt() throws Exception {
        when(service.derive(eq(project),eq(scenario),eq(version),any())).thenReturn(
                new DraftScenarioCreationService.DraftReceipt(scenario,UUID.randomUUID(),2,"DRAFT"));
        mvc.perform(post(url()+"/derive").header(AdminMutationFilter.HEADER,"fixture-only").contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.versionNumber").value(2)).andExpect(jsonPath("$.publicationStatus").value("DRAFT"));
    }
    @ParameterizedTest @ValueSource(strings={"X-Actor-Id","X-User-Id","X-Permissions","X-Role"})
    void identityHeadersCannotAuthorizeOrChangeActor(String header) throws Exception {
        mvc.perform(put(url()+"/structured-edit").header(AdminMutationFilter.HEADER,"fixture-only").header(header,"injected")
                .contentType(MediaType.APPLICATION_JSON).content(body())).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
    @Test void missingCredentialDoesNotOpenSharedMutation() throws Exception {
        mvc.perform(post(url()+"/derive").contentType(MediaType.APPLICATION_JSON).content(body())).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }
    @Test void invalidArgumentsReturn422RatherThanAnInternalServerError() throws Exception {
        when(service.save(any(),any(),any(),any())).thenThrow(new InvalidRobotPlanException("Argument invalide"));
        mvc.perform(put(url()+"/structured-edit").header(AdminMutationFilter.HEADER,"fixture-only").contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("PLAN_INVALID"));
    }
    @Test void staleVersionReturns409AndPermissionDenialRemains403() throws Exception {
        for(int status:new int[]{409,403}) {
            doThrow(new PreviewException(status,"EXPECTED_REFUSAL")).when(service).save(any(),any(),any(),any());
            mvc.perform(put(url()+"/structured-edit").header(AdminMutationFilter.HEADER,"fixture-only").contentType(MediaType.APPLICATION_JSON).content(body()))
                    .andExpect(status().is(status)).andExpect(jsonPath("$.code").value("EXPECTED_REFUSAL"));
        }
    }
    @Test void unknownClientFieldsAreRejected() throws Exception {
        mvc.perform(post(url()+"/derive").header(AdminMutationFilter.HEADER,"fixture-only").contentType(MediaType.APPLICATION_JSON)
                .content(body().replace("}",",\"role\":\"ADMIN\"}"))).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
}
