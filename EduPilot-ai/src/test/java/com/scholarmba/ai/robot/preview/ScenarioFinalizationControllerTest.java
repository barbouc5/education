package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.security.AdminMutationFilter;
import com.scholarmba.ai.robot.exception.OllamaUnavailableException;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ScenarioFinalizationControllerTest {
    final UUID project=UUID.randomUUID(),scenario=UUID.randomUUID(),version=UUID.randomUUID();
    final ScenarioFinalizationService service=mock(ScenarioFinalizationService.class);
    MockMvc mvc;
    String root(){return "/api/test-projects/"+project;}
    String url(){return root()+"/scenarios/"+scenario+"/versions/"+version+"/finalization";}
    @BeforeEach void setup(){mvc=MockMvcBuilders.standaloneSetup(new ScenarioFinalizationController(service))
        .setControllerAdvice(new StructuredScenarioVersionExceptionHandler()).addFilter(new AdminMutationFilter("fixture-only")).build();}
    @Test void emptyDraftReturnsNormalScenarioVersionReceipt() throws Exception {
        when(service.create(eq(project),any())).thenReturn(new DraftScenarioCreationService.DraftReceipt(scenario,version,1,"DRAFT"));
        mvc.perform(post(root()+"/scenario-finalization-drafts").header(AdminMutationFilter.HEADER,"fixture-only").contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":\""+scenario+"\",\"name\":\"Élèves\",\"description\":\"Vérifier la liste des élèves\",\"steps\":[]}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.versionId").value(version.toString()));
    }
    @Test void importedPreviewIsAProtectedProposalNotAnImplicitSave() throws Exception {
        mvc.perform(post(url()+"/preview-proposals").contentType(MediaType.APPLICATION_JSON).content("{\"revision\":1}"))
                .andExpect(status().isUnauthorized());verifyNoInteractions(service);
        when(service.importPreview(eq(project),eq(scenario),eq(version),any())).thenThrow(new PreviewException(409,"FINALIZATION_REVISION_STALE"));
        mvc.perform(post(url()+"/preview-proposals").header(AdminMutationFilter.HEADER,"fixture-only").contentType(MediaType.APPLICATION_JSON).content("{\"revision\":1}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FINALIZATION_REVISION_STALE"));
        verify(service,never()).save(any(),any(),any(),any());
    }
    @Test void mutationWithoutCredentialIsRefused() throws Exception {
        mvc.perform(post(url()+"/compile").contentType(MediaType.APPLICATION_JSON).content("{\"revision\":1}"))
                .andExpect(status().isUnauthorized());verifyNoInteractions(service);
    }
    @Test void injectedIdentityHeaderIsRefusedEvenWithTechnicalCredential() throws Exception {
        mvc.perform(get(url()).header("X-Actor-Id",UUID.randomUUID().toString())).andExpect(status().isBadRequest());verifyNoInteractions(service);
    }
    @Test void projectPermissionDenialAndStaleProposalsKeepTheirStatusCodes() throws Exception {
        for(int status:new int[]{403,409}) {
            doThrow(new PreviewException(status,"EXPECTED_REFUSAL")).when(service).accept(any(),any(),any(),any());
            mvc.perform(post(url()+"/accept").header(AdminMutationFilter.HEADER,"fixture-only").contentType(MediaType.APPLICATION_JSON).content("{\"revision\":1}"))
                    .andExpect(status().is(status)).andExpect(jsonPath("$.code").value("EXPECTED_REFUSAL"));
        }
    }
    @Test void unavailableOllamaIsAnExplicitErrorAndNoSaveIsCalled() throws Exception {
        when(service.propose(any(),any(),any(),any())).thenThrow(new OllamaUnavailableException("simulated",null));
        mvc.perform(post(url()+"/proposals").header(AdminMutationFilter.HEADER,"fixture-only").contentType(MediaType.APPLICATION_JSON).content("{\"revision\":1,\"mode\":\"ALL\"}"))
                .andExpect(status().isBadGateway()).andExpect(jsonPath("$.code").value("AI_SERVICE_UNAVAILABLE"));
        verify(service,never()).save(any(),any(),any(),any());
    }
    @Test void impersonationInCreateBodyIsRejected() throws Exception {
        mvc.perform(post(root()+"/scenario-finalization-drafts").header(AdminMutationFilter.HEADER,"fixture-only").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\":\"ADMIN\"}")).andExpect(status().isBadRequest());verifyNoInteractions(service);
    }
}
