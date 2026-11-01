package com.scholarmba.ai.project.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.cleanup.*;
import com.scholarmba.ai.robot.preview.PreviewException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.*;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class EduPilotSecurityContextTest {
    static final UUID PROJECT = CreatorProjectPermissionsTest.HISTORICAL;
    final ProjectActorPermissionRepository grants = mock(ProjectActorPermissionRepository.class);
    final DeletionService deletions = mock(DeletionService.class);
    MockEnvironment env(String permissions) {
        return CreatorProjectPermissionsTest.local(permissions)
                .withProperty("edupilot.security.local-operations", "MANAGE_PROJECT,DELETE_DRAFT,ARCHIVE_SCENARIO,PREPARE_ROBOT_SOURCE,PUBLISH_SCENARIO,EXECUTE_SCENARIO,MANAGE_CATALOG");
    }
    EduPilotSecurityContext context(MockEnvironment env, LocalDraftSecurity local) {
        return new EduPilotSecurityContext(local, local, new LocalOperationAuthorization(env, local), env);
    }
    MockMvc mvc(MockEnvironment env) {
        var local = new LocalDraftSecurity(env, grants);
        var operations = new LocalOperationAuthorization(env, local);
        var context = context(env, local);
        return MockMvcBuilders.standaloneSetup(new SecurityContextController(context), new DeletionController(deletions, local),
                        new CreatorProjectPermissionsTest.Probe(), new ReplayProbe())
                .setControllerAdvice(new DeletionExceptionHandler())
                .addFilters(new AdminMutationFilter("server-only-never-exposed", env, operations, context))
                .addInterceptors(new LocalProjectWebSecurity(new LocalProjectPermissionService(local, grants), new ObjectMapper(), context).interceptor())
                .build();
    }
    @org.springframework.web.bind.annotation.RestController
    static class ReplayProbe {
        @org.springframework.web.bind.annotation.PostMapping("/api/test-projects/{projectId}/robot-executions/{executionId}/replay")
        String replay() { return "done"; }
    }
    @Test void contextUsesServerIdentityAndOnlyEffectiveProjectPermissions() throws Exception {
        mvc(env("PROJECT_ACCESS,CREATE_DRAFT")).perform(get("/api/security/me").param("projectId", PROJECT.toString()))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.userId").value(CreatorProjectPermissionsTest.ACTOR.toString()))
                .andExpect(jsonPath("$.authenticationMode").value("LOCAL"))
                .andExpect(jsonPath("$.actions").value(org.hamcrest.Matchers.hasItem("SCENARIO_DELETE")))
                .andExpect(jsonPath("$.actions").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("SCENARIO_PUBLISH"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("server-only-never-exposed"))));
    }
    @Test void globalContextDoesNotInventProjectPermissions() throws Exception {
        mvc(env("PROJECT_ACCESS,CREATE_DRAFT")).perform(get("/api/security/me"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.actions").isEmpty())
                .andExpect(jsonPath("$.permissions").isEmpty()).andExpect(jsonPath("$.canCreateProject").value(true));
    }
    @Test void contextRefusesUnauthorizedProject() throws Exception {
        mvc(env("PROJECT_ACCESS,CREATE_DRAFT")).perform(get("/api/security/me").param("projectId", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden());
    }
    @Test void authorizedDraftDeletionNeedsNoTechnicalToken() throws Exception {
        var id = UUID.randomUUID();
        mvc(env("PROJECT_ACCESS,CREATE_DRAFT")).perform(delete("/api/test-projects/{p}/scenarios/{s}", PROJECT, id)
                .contentType("application/json").content("{\"confirmationName\":\"Dedicated test draft\",\"expectedToken\":\"fresh\"}"))
                .andExpect(status().isNoContent());
        verify(deletions).delete(eq(new DeletionService.Key(PROJECT, DeletionService.Target.SCENARIO, null, id)),
                eq(new DeletionService.Confirmation("Dedicated test draft", "fresh")));
    }
    @Test void deletionDeniedWithoutPermissionEvenWithAdminToken() throws Exception {
        mvc(env("PROJECT_ACCESS")).perform(delete("/api/test-projects/{p}/scenarios/{s}", PROJECT, UUID.randomUUID())
                .header(AdminMutationFilter.HEADER, "server-only-never-exposed")
                .contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(deletions);
    }
    @Test void operationAllowlistCannotBeBypassedWithAdminTokenOrClientIdentity() throws Exception {
        var env = env("PROJECT_ACCESS,CREATE_DRAFT").withProperty("edupilot.security.local-operations", "MANAGE_PROJECT");
        mvc(env).perform(delete("/api/test-projects/{p}/scenarios/{s}", PROJECT, UUID.randomUUID())
                .header(AdminMutationFilter.HEADER, "server-only-never-exposed").contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        mvc(env("PROJECT_ACCESS,CREATE_DRAFT")).perform(delete("/api/test-projects/{p}/scenarios/{s}", PROJECT, UUID.randomUUID())
                .header("X-User-Id", "client").contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(deletions);
    }
    @Test void lifecycleRefusalsRemainIndependentOfAuthorization() throws Exception {
        doThrow(new PreviewException(409, "DELETION_CONFLICT")).when(deletions).delete(any(), any());
        mvc(env("PROJECT_ACCESS,CREATE_DRAFT")).perform(delete("/api/test-projects/{p}/scenarios/{s}", PROJECT, UUID.randomUUID())
                .contentType("application/json").content("{\"confirmationName\":\"Dedicated test draft\",\"expectedToken\":\"stale\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DELETION_CONFLICT"));
    }
    @ParameterizedTest @ValueSource(strings = {"business-validation", "robot-source", "publish", "executions", "replay"})
    void everyLifecycleOperationRetainsItsPermission(String action) throws Exception {
        String path = action.equals("replay") ? "/api/test-projects/" + PROJECT + "/robot-executions/" + UUID.randomUUID() + "/replay"
                : "/api/test-projects/" + PROJECT + "/scenarios/" + UUID.randomUUID() + "/versions/" + UUID.randomUUID() + "/" + action;
        mvc(env("PROJECT_ACCESS,CREATE_DRAFT")).perform(post(path))
                .andExpect(status().isForbidden());
    }
    @Test void localModeCannotBeEnabledEvenWithLocalProfileWhenSharedIsRequired() {
        assertThatThrownBy(() -> new LocalDraftSecurity(env("PROJECT_ACCESS")
                .withProperty("edupilot.security.shared.required", "true"), grants))
                .hasMessage("LOCAL_IDENTITY_FORBIDDEN_IN_SHARED_ENVIRONMENT");
    }
    @Test void sharedEndpointRequiresAuthenticatedIdentityAndRejectsTechnicalTokenAsIdentity() throws Exception {
        var env = new MockEnvironment().withProperty("edupilot.security.shared.required", "true");
        CurrentActorProvider missing = () -> null;
        var auth = mock(ProjectAuthorizationService.class);
        var local = new LocalDraftSecurity(new MockEnvironment());
        var operations = new LocalOperationAuthorization(new MockEnvironment(), local);
        var context = new EduPilotSecurityContext(missing, auth, operations, env);
        var mvc = MockMvcBuilders.standaloneSetup(new SecurityContextController(context), new DeletionController(deletions, missing))
                .addFilters(new AdminMutationFilter("server-only-never-exposed", env, operations, context)).build();
        mvc.perform(get("/api/security/me")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/test-projects/{p}/scenarios/{s}", PROJECT, UUID.randomUUID())
                .header(AdminMutationFilter.HEADER, "server-only-never-exposed"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(deletions, auth);
    }
    @Test void sharedAdapterUsesSameContextAndExplicitAdministrativeCapabilities() {
        var actor = new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.AUTHENTICATED);
        var auth = mock(ProjectAuthorizationService.class);
        var env = new MockEnvironment().withProperty("edupilot.security.shared.required", "true");
        var context = new EduPilotSecurityContext(() -> actor, auth,
                new LocalOperationAuthorization(new MockEnvironment(), new LocalDraftSecurity(new MockEnvironment())), env);
        var view = context.view(PROJECT);
        assertThat(view.authenticationMode()).isEqualTo("SHARED");
        assertThat(view.actions()).doesNotContain(EduPilotSecurityContext.Action.SCENARIO_DELETE);
        when(auth.allowsOperation(actor, PROJECT, "DELETE_DRAFT")).thenReturn(true);
        context.require(PROJECT, EduPilotSecurityContext.Action.SCENARIO_DELETE);
        verify(auth, atLeastOnce()).require(actor, PROJECT, CREATE_DRAFT);
    }
    @Test void sharedBusinessFacadeUsesAuthenticatedProviderAndNeverCreatesLocalGrants() {
        var actor = new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.AUTHENTICATED);
        var local = new LocalDraftSecurity(new MockEnvironment());
        var auth = mock(ProjectAuthorizationService.class);
        var service = new LocalProjectPermissionService(local, grants, () -> actor, auth,
                new MockEnvironment().withProperty("edupilot.security.shared.required", "true"));
        service.require(PROJECT, CREATE_DRAFT);
        verify(auth).require(actor, PROJECT, PROJECT_ACCESS);
        verify(auth).require(actor, PROJECT, CREATE_DRAFT);
        assertThatThrownBy(service::beforeCreation).hasMessage("PROJECT_PERMISSION_DENIED");
        when(auth.allowsProjectCreation(actor)).thenReturn(true);
        service.beforeCreation(); service.created(PROJECT);
        verifyNoInteractions(grants);
    }
    @Test void sharedProjectReadsFailClosedWithoutIdentity() throws Exception {
        var env = new MockEnvironment().withProperty("edupilot.security.shared.required", "true");
        var local = new LocalDraftSecurity(new MockEnvironment());
        CurrentActorProvider missing = () -> null;
        var auth = mock(ProjectAuthorizationService.class);
        var context = new EduPilotSecurityContext(missing, auth, new LocalOperationAuthorization(new MockEnvironment(), local), env);
        var service = new LocalProjectPermissionService(local, grants, missing, auth, env);
        var mvc = MockMvcBuilders.standaloneSetup(new CreatorProjectPermissionsTest.Probe())
                .addInterceptors(new LocalProjectWebSecurity(service, new ObjectMapper(), context).interceptor()).build();
        mvc.perform(get("/api/test-projects/{p}/environments", PROJECT))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTHENTICATED_IDENTITY_REQUIRED"));
        mvc.perform(get("/api/robot-executions/{id}", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(auth);
    }
    @Test void infrastructureFailuresAreNotReportedAsEmptySuccessfulPermissions() {
        var local = new LocalDraftSecurity(env("PROJECT_ACCESS,CREATE_DRAFT"), grants);
        var auth = mock(ProjectAuthorizationService.class);
        doThrow(new PreviewException(503, "PERMISSIONS_UNAVAILABLE")).when(auth).require(any(), any(), eq(CREATE_DRAFT));
        var context = new EduPilotSecurityContext(local, auth, new LocalOperationAuthorization(env("PROJECT_ACCESS"), local), env("PROJECT_ACCESS"));
        assertThatThrownBy(() -> context.view(PROJECT)).hasMessage("PERMISSIONS_UNAVAILABLE");
    }
}
