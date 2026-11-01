package com.scholarmba.ai.cleanup;

import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.preview.PreviewException;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class DeletionControllerTest {
    final UUID p=UUID.randomUUID(); final DeletionService service=mock(DeletionService.class);
    final CurrentActorProvider actors=mock(CurrentActorProvider.class); MockMvc mvc;
    static final String BODY="{\"confirmationName\":\"Name\",\"expectedToken\":\"stamp\"}";
    @BeforeEach void setup() {when(actors.currentActor()).thenReturn(new ActorIdentity(UUID.randomUUID(),ActorIdentity.Origin.SIMULATED));mvc=MockMvcBuilders.standaloneSetup(new DeletionController(service,actors)).setControllerAdvice(new DeletionExceptionHandler()).addFilters(new AdminMutationFilter("test-admin")).build();}
    String path(String suffix) {return "/api/test-projects/"+p+suffix.replace("{s}",p.toString()).replace("{v}",UUID.randomUUID().toString());}
    @ParameterizedTest @ValueSource(strings={"","/scenarios/{s}","/scenarios/{s}/versions/{v}","/robot-catalog/keywords/{s}/permanent","/robot-catalog/keywords/{s}/arguments/{v}","/robot-catalog/configuration"})
    void deletionRoutesReturn204OnlyAfterServiceSuccess(String suffix) throws Exception {mvc.perform(delete(path(suffix)).header(AdminMutationFilter.HEADER,"test-admin").contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isNoContent());verify(service).delete(argThat(k->k.project().equals(p)),eq(new DeletionService.Confirmation("Name","stamp")));}
    @ParameterizedTest @ValueSource(strings={"","/scenarios/{s}","/scenarios/{s}/versions/{v}","/robot-catalog/keywords/{s}/permanent","/robot-catalog/keywords/{s}/arguments/{v}","/robot-catalog/configuration"})
    void adminTokenStillRequiredForEveryDelete(String suffix) throws Exception {mvc.perform(delete(path(suffix)).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isUnauthorized());verifyNoInteractions(service);}
    @Test void existingProjectPermissionFailureIs403() throws Exception {doThrow(new PreviewException(403,"PROJECT_PERMISSION_DENIED")).when(service).delete(any(),any());mvc.perform(delete(path("")).header(AdminMutationFilter.HEADER,"test-admin").contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PROJECT_PERMISSION_DENIED"));}
    @Test void unknownScopedTargetIs404() throws Exception {doThrow(new PreviewException(404,"DELETION_TARGET_NOT_FOUND")).when(service).delete(any(),any());mvc.perform(delete(path("")).header(AdminMutationFilter.HEADER,"test-admin").contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isNotFound());}
    @Test void blockersRemainStructuredAndVisible() throws Exception {doThrow(new DeletionBlockedException(List.of("Version publiée"))).when(service).delete(any(),any());mvc.perform(delete(path("")).header(AdminMutationFilter.HEADER,"test-admin").contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isConflict()).andExpect(jsonPath("$.dependencies[0]").value("Version publiée"));}
    @Test void dependencyOptionsUseExistingProjectScope() throws Exception {when(service.options(any())).thenReturn(new DeletionService.Options("Name","stamp",false,List.of("Preuve D6")));mvc.perform(get(path("/deletion-options")).param("type","PROJECT")).andExpect(status().isOk()).andExpect(jsonPath("$.allowed").value(false));}
    @Test void invalidTargetKindIs400() throws Exception {mvc.perform(get(path("/deletion-options")).param("type","RESOURCE")).andExpect(status().isBadRequest());verifyNoInteractions(service);}
    @Test void malformedBodyCannotDelete() throws Exception {mvc.perform(delete(path("")).header(AdminMutationFilter.HEADER,"test-admin").contentType(MediaType.APPLICATION_JSON).content("{")).andExpect(status().isBadRequest());verifyNoInteractions(service);}

    @Test void projectEligibilityChecksAdminAndProjectScopeWithoutDeleting() throws Exception {
        when(service.options(any())).thenReturn(new DeletionService.Options("Projet", "stamp", false, List.of("3 scénarios associés.", "5 exécutions à conserver.")));
        mvc.perform(get(path("/project-deletion-options")).header(AdminMutationFilter.HEADER,"test-admin"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.allowed").value(false))
                .andExpect(jsonPath("$.blockers[0]").value("3 scénarios associés."));
        verify(service).options(new DeletionService.Key(p, DeletionService.Target.PROJECT, null, null));
        verify(service, never()).delete(any(),any());
    }
    @ParameterizedTest @ValueSource(strings={"", "wrong"})
    void projectEligibilityCannotAdvertiseDeletionWithoutValidAdminCredential(String token) throws Exception {
        mvc.perform(get(path("/project-deletion-options")).header(AdminMutationFilter.HEADER,token))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("ADMIN_TOKEN_INVALID"));
        verifyNoInteractions(service);
    }
    @Test void projectEligibilityPreservesPermissionDeniedAndDoesNotTurnItIntoEmptyDependencies() throws Exception {
        when(service.options(any())).thenThrow(new PreviewException(403,"PROJECT_PERMISSION_DENIED"));
        mvc.perform(get(path("/project-deletion-options")).header(AdminMutationFilter.HEADER,"test-admin"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PROJECT_PERMISSION_DENIED"));
    }
    @Test void existingDependencyOptionsReadContractIsUnchanged() throws Exception {
        when(service.options(any())).thenReturn(new DeletionService.Options("Projet", "stamp", true, List.of()));
        mvc.perform(get(path("/deletion-options")).param("type","PROJECT"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.allowed").value(true));
    }
    @Test void reproduceConfiguredLocalIdentityRefusalBeforeAnyDependencyQuery() throws Exception {
        var environment = new org.springframework.mock.env.MockEnvironment();environment.setActiveProfiles("local");
        environment.setProperty("edupilot.security.local-mock.enabled","true");
        environment.setProperty("edupilot.security.local-mock.actor-id",UUID.randomUUID().toString());
        environment.setProperty("edupilot.security.local-mock.projects","00000000-0000-0000-0000-000000000001");
        environment.setProperty("edupilot.security.local-mock.permissions","PROJECT_ACCESS");
        var security = new LocalDraftSecurity(environment);
        var jdbc=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var realService=new DeletionService(jdbc,new ProjectAccessGuard(security,security));
        var localMvc=MockMvcBuilders.standaloneSetup(new DeletionController(realService,security))
                .setControllerAdvice(new DeletionExceptionHandler()).addFilters(new AdminMutationFilter("test-admin")).build();
        localMvc.perform(get("/api/test-projects/23d38e21-e510-4bcc-a5aa-6f17b23c12df/deletion-options").param("type","PROJECT"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PROJECT_PERMISSION_DENIED"))
                .andExpect(jsonPath("$.message").value("Suppression impossible : vous ne disposez pas des autorisations nécessaires pour ce projet."));
        localMvc.perform(get("/api/test-projects/23d38e21-e510-4bcc-a5aa-6f17b23c12df/project-deletion-options").header(AdminMutationFilter.HEADER,"test-admin"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PROJECT_PERMISSION_DENIED"));
        verifyNoInteractions(jdbc); // authorization precedes dependency inspection; no new grants
    }

    @Test void headRequestCannotBypassAdministrativeEligibilityCheck() throws Exception {
        mvc.perform(head(path("/project-deletion-options"))).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }
    @ParameterizedTest @ValueSource(strings={"SCENARIO","VERSION","KEYWORD","ARGUMENT","CATALOG"})
    void eligibilityIsNonDestructiveScopedAndNeverCached(String type) throws Exception {
        when(service.options(any())).thenReturn(new DeletionService.Options("Élément","stamp",false,List.of("Validation métier immuable.","Attestation V4 à conserver.")));
        UUID parent=UUID.randomUUID(),item=UUID.randomUUID();
        mvc.perform(get(path("/deletion-eligibility")).param("type",type).param("parentId",parent.toString()).param("itemId",item.toString()).header(AdminMutationFilter.HEADER,"test-admin"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.allowed").value(false)).andExpect(jsonPath("$.blockers[0]").value("Validation métier immuable."));
        verify(service).options(new DeletionService.Key(p,DeletionService.Target.valueOf(type),parent,item));
        verify(service,never()).delete(any(),any());
    }
    @ParameterizedTest @ValueSource(strings={"GET","HEAD"})
    void eligibilityRequiresAdministrativeToken(String method) throws Exception {
        var request=method.equals("HEAD")?head(path("/deletion-eligibility")):get(path("/deletion-eligibility"));
        mvc.perform(request.param("type","SCENARIO")).andExpect(status().isUnauthorized());verifyNoInteractions(service);
    }
    @Test void eligibilityPreservesProjectPermissionFailure() throws Exception {
        when(service.options(any())).thenThrow(new PreviewException(403,"PROJECT_PERMISSION_DENIED"));
        mvc.perform(get(path("/deletion-eligibility")).param("type","KEYWORD").header(AdminMutationFilter.HEADER,"test-admin"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PROJECT_PERMISSION_DENIED"))
                .andExpect(jsonPath("$.message").value("Suppression impossible : vous ne disposez pas des autorisations nécessaires pour ce projet."));
        verify(service,never()).delete(any(),any());
    }
    @Test void eligibilityPreservesMissingTarget() throws Exception {
        when(service.options(any())).thenThrow(new PreviewException(404,"DELETION_TARGET_NOT_FOUND"));
        mvc.perform(get(path("/deletion-eligibility")).param("type","VERSION").header(AdminMutationFilter.HEADER,"test-admin"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("DELETION_TARGET_NOT_FOUND"));
    }
    @Test void pathParametersCannotBypassTheEligibilityAdministrativeGate() throws Exception {
        mvc.perform(get(path("/deletion-eligibility;client=value")).param("type","SCENARIO"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }
}
