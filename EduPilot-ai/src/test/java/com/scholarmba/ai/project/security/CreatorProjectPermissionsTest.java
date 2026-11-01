package com.scholarmba.ai.project.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CreatorProjectPermissionsTest {
    static final UUID HISTORICAL=UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID ACTOR=UUID.fromString("00000000-0000-0000-0000-000000000002");
    static MockEnvironment local(String permissions) {
        var env=new MockEnvironment(); env.setActiveProfiles("local");
        return env.withProperty("edupilot.security.local-mock.enabled","true")
                .withProperty(LocalDraftSecurity.CREATOR_GRANTS,"true")
                .withProperty("edupilot.security.local-mock.actor-id",ACTOR.toString())
                .withProperty("edupilot.security.local-mock.projects",HISTORICAL.toString())
                .withProperty("edupilot.security.local-mock.permissions",permissions);
    }
    @ParameterizedTest @ValueSource(strings={"integration","production","staging","test"})
    void cannotEnableOutsideLocal(String profile) {
        var env=local("PROJECT_ACCESS");env.setActiveProfiles(profile);
        assertThatThrownBy(()->new LocalDraftSecurity(env,mock(ProjectActorPermissionRepository.class))).isInstanceOf(IllegalStateException.class);
    }
    @Test void explicitIdentityAndRepositoryRequired() {
        assertThatThrownBy(()->new LocalDraftSecurity(local("PROJECT_ACCESS"))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->new LocalDraftSecurity(local("PROJECT_ACCESS").withProperty("edupilot.security.local-mock.enabled","false"),mock(ProjectActorPermissionRepository.class))).isInstanceOf(IllegalStateException.class);
    }
    @Test void configurationIsACeilingEvenForPersistedGrants() {
        var repo=mock(ProjectActorPermissionRepository.class);var sec=new LocalDraftSecurity(local("PROJECT_ACCESS,CREATE_DRAFT"),repo);
        var p=UUID.randomUUID();when(repo.contains(sec.currentActor(),p,PROJECT_ACCESS)).thenReturn(true);
        sec.require(sec.currentActor(),p,PROJECT_ACCESS);
        assertThat(sec.creatorPermissions()).containsExactlyInAnyOrder(PROJECT_ACCESS,CREATE_DRAFT);
        assertThatThrownBy(()->sec.require(sec.currentActor(),p,EXECUTE_SCENARIO)).hasMessage("PROJECT_PERMISSION_DENIED");
        assertThatThrownBy(()->sec.require(new ActorIdentity(ACTOR,ActorIdentity.Origin.AUTHENTICATED),p,PROJECT_ACCESS)).hasMessage("PROJECT_PERMISSION_DENIED");
        verify(repo,never()).contains(any(),any(),eq(EXECUTE_SCENARIO));
    }
    @Test void historicalAllowlistIsUnchangedAndDisabledModeIgnoresPersistentRows() {
        var repo=mock(ProjectActorPermissionRepository.class);
        var sec=new LocalDraftSecurity(local("PROJECT_ACCESS").withProperty(LocalDraftSecurity.CREATOR_GRANTS,"false"),repo);
        sec.require(sec.currentActor(),HISTORICAL,PROJECT_ACCESS);
        assertThatThrownBy(()->sec.require(sec.currentActor(),UUID.randomUUID(),PROJECT_ACCESS)).hasMessage("PROJECT_PERMISSION_DENIED");verifyNoInteractions(repo);
    }
    @Test void missingAccessPreventsCreation() {
        var sec=new LocalDraftSecurity(local("CREATE_DRAFT"),mock(ProjectActorPermissionRepository.class));
        assertThatThrownBy(sec::creatorPermissions).hasMessage("PROJECT_CREATION_ACCESS_NOT_CONFIGURED");
    }
    @RestController static class Probe {
        @PostMapping({"/api/test-projects/{projectId}/scenarios/{scenarioId}/versions/{versionId}/business-validation",
                "/api/test-projects/{projectId}/scenarios/{scenarioId}/versions/{versionId}/robot-source",
                "/api/test-projects/{projectId}/scenarios/{scenarioId}/versions/{versionId}/publish",
                "/api/test-projects/{projectId}/scenarios/{scenarioId}/versions/{versionId}/executions",
                "/api/test-projects/{projectId}/scenarios/{scenarioId}/versions/{versionId}/replay"})
        String mutate(@PathVariable UUID projectId,@PathVariable UUID scenarioId,@PathVariable UUID versionId){return "done";}
        @GetMapping("/api/test-projects/{projectId}/environments") String read(@PathVariable UUID projectId){return "done";}
        @GetMapping("/api/robot-executions/{executionId}") String legacy(@PathVariable UUID executionId){return "done";}
        @PostMapping("/api/robot-executions") String legacyStart(){return "done";}
    }
    @ParameterizedTest @ValueSource(strings={"business-validation","robot-source","publish","executions","replay"})
    void lifecycleRoutesRequireTheirOwnPermission(String action) throws Exception {
        var env=local("PROJECT_ACCESS");var repo=mock(ProjectActorPermissionRepository.class);var sec=new LocalDraftSecurity(env,repo);
        var mvc=MockMvcBuilders.standaloneSetup(new Probe()).addInterceptors(new LocalProjectWebSecurity(new LocalProjectPermissionService(sec,repo),new ObjectMapper()).interceptor()).build();
        mvc.perform(post("/api/test-projects/{p}/scenarios/{s}/versions/{v}/{a}",HISTORICAL,UUID.randomUUID(),UUID.randomUUID(),action))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PROJECT_PERMISSION_DENIED"));
    }
    @Test void administrativeTokenDoesNotGrantProjectAccessAndUnscopedReadFailsClosed() throws Exception {
        var env=local("PROJECT_ACCESS");var repo=mock(ProjectActorPermissionRepository.class);var sec=new LocalDraftSecurity(env,repo);
        var mvc=MockMvcBuilders.standaloneSetup(new Probe()).addFilters(new AdminMutationFilter("test-only",env))
                .addInterceptors(new LocalProjectWebSecurity(new LocalProjectPermissionService(sec,repo),new ObjectMapper()).interceptor()).build();
        mvc.perform(get("/api/test-projects/{p}/environments",UUID.randomUUID()).header(AdminMutationFilter.HEADER,"test-only")).andExpect(status().isForbidden());
        mvc.perform(get("/api/robot-executions/{id}",UUID.randomUUID())).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EXECUTION_PROJECT_CONTEXT_REQUIRED"));
        mvc.perform(post("/api/robot-executions")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/robot-executions;ignored=value")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/robot-scenarios/generate;ignored=value")).andExpect(status().isUnauthorized());
    }
}
