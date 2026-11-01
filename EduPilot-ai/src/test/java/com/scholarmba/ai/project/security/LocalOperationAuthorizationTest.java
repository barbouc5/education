package com.scholarmba.ai.project.security;

import com.scholarmba.ai.robot.preview.PreviewException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class LocalOperationAuthorizationTest {
    static final String PROJECT = "00000000-0000-0000-0000-000000000001";
    static final String SCENARIO = "00000000-0000-0000-0000-000000000002";
    MockEnvironment env() {
        var env = new MockEnvironment().withProperty("edupilot.security.local-mock.enabled", "true")
                .withProperty(LocalDraftSecurity.CREATOR_GRANTS, "true")
                .withProperty("edupilot.security.local-mock.actor-id", SCENARIO)
                .withProperty("edupilot.security.local-mock.projects", PROJECT)
                .withProperty("edupilot.security.local-mock.permissions", "PROJECT_ACCESS,CREATE_DRAFT,EXECUTE_SCENARIO")
                .withProperty("edupilot.security.local-operations", "DELETE_DRAFT,EXECUTE_SCENARIO,MANAGE_PROJECT");
        env.setActiveProfiles("local"); return env;
    }
    LocalOperationAuthorization gate(MockEnvironment env) {
        return new LocalOperationAuthorization(env, new LocalDraftSecurity(env, mock(ProjectActorPermissionRepository.class)));
    }
    @Test void deletionRequiresExplicitOperationAndProjectPermission() {
        var env = env(); var request = new MockHttpServletRequest("DELETE", "/api/test-projects/" + PROJECT + "/scenarios/" + SCENARIO);
        assertThat(gate(env).authorize(request)).isTrue();
        env.setProperty("edupilot.security.local-mock.permissions", "PROJECT_ACCESS");
        assertThatThrownBy(() -> gate(env).authorize(request)).isInstanceOf(PreviewException.class);
    }
    @Test void wrongProjectAndMissingOperationAreRejected() {
        var gate = gate(env());
        assertThatThrownBy(() -> gate.authorize(new MockHttpServletRequest("DELETE", "/api/test-projects/" + SCENARIO + "/scenarios/" + PROJECT)))
                .isInstanceOf(PreviewException.class);
        assertThat(gate.authorize(new MockHttpServletRequest("POST", "/api/test-projects/" + PROJECT + "/robot-catalog/certify"))).isFalse();
        assertThat(gate.authorize(new MockHttpServletRequest("DELETE", "/api/test-projects/" + PROJECT + "/robot-catalog/configuration"))).isFalse();
    }
    @ParameterizedTest @ValueSource(strings={"staging", "integration", "local,production", "test"})
    void localOperationsCannotStartInSharedProfiles(String profiles) {
        var env = env(); env.setActiveProfiles(profiles.split(","));
        var security = mock(LocalDraftSecurity.class); when(security.creatorGrantsEnabled()).thenReturn(true);
        assertThatThrownBy(() -> new LocalOperationAuthorization(env, security)).isInstanceOf(IllegalStateException.class);
    }
    @Test void browserOriginAndCrossSiteChecksAreEnforced() {
        var gate = gate(env()); var request = new MockHttpServletRequest("POST", "/api/test-projects");
        request.addHeader("Origin", "https://attacker.example");
        assertThatThrownBy(() -> gate.checkBrowser(request)).isInstanceOf(PreviewException.class);
        request.removeHeader("Origin"); request.addHeader("Origin", "http://127.0.0.1:14300");
        assertThatCode(() -> gate.checkBrowser(request)).doesNotThrowAnyException();
        request.addHeader("Sec-Fetch-Site", "cross-site");
        assertThatThrownBy(() -> gate.checkBrowser(request)).isInstanceOf(PreviewException.class);
    }
    @Test void disabledByDefaultAndUnknownOperationsFailClosed() {
        var env = env(); env.setProperty("edupilot.security.local-operations", "");
        assertThat(gate(env).authorize(new MockHttpServletRequest("DELETE", "/api/test-projects/" + PROJECT))).isFalse();
        env.setProperty("edupilot.security.local-operations", "EVERYTHING");
        assertThatThrownBy(() -> gate(env)).isInstanceOf(IllegalStateException.class);
    }
    @Test void filterPerformsLocalAuthorizationWithoutAdministrativeToken() throws Exception {
        var env = env(); var filter = new AdminMutationFilter("server-only", env, gate(env));
        var response = new org.springframework.mock.web.MockHttpServletResponse();
        var chain = mock(jakarta.servlet.FilterChain.class);
        var request = new MockHttpServletRequest("DELETE", "/api/test-projects/" + PROJECT + "/scenarios/" + SCENARIO);
        filter.doFilter(request, response, chain);
        verify(chain).doFilter(request, response);
        request = new MockHttpServletRequest("DELETE", "/api/test-projects/" + SCENARIO + "/scenarios/" + PROJECT);
        response = new org.springframework.mock.web.MockHttpServletResponse();
        filter.doFilter(request, response, mock(jakarta.servlet.FilterChain.class));
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).doesNotContain("server-only");
    }
    @Test void structuredVersionWritesRequireExplicitProjectRightsAndLocalOperation() {
        for (String suffix:new String[]{"/derive","/structured-edit","/finalization","/finalization/proposals","/finalization/preview-proposals","/finalization/accept","/finalization/compile"}) {
            String method=suffix.equals("/structured-edit") || suffix.equals("/finalization")?"PUT":"POST";
            var request=new MockHttpServletRequest(method,"/api/test-projects/"+PROJECT+"/scenarios/"+SCENARIO+"/versions/"+SCENARIO+suffix);
            assertThat(gate(env()).authorize(request)).isTrue();
            var denied=env(); denied.setProperty("edupilot.security.local-mock.permissions","PROJECT_ACCESS");
            assertThatThrownBy(()->gate(denied).authorize(request)).isInstanceOf(PreviewException.class);
            var disabled=env(); disabled.setProperty("edupilot.security.local-operations","DELETE_DRAFT");
            assertThat(gate(disabled).authorize(request)).isFalse();
        }
    }

    @Test void incompleteDraftCreationStillRequiresProjectCreationRights() {
        var request=new MockHttpServletRequest("POST","/api/test-projects/"+PROJECT+"/scenario-finalization-drafts");
        assertThat(gate(env()).authorize(request)).isTrue();
        var denied=env();denied.setProperty("edupilot.security.local-mock.permissions","PROJECT_ACCESS");
        assertThatThrownBy(()->gate(denied).authorize(request)).isInstanceOf(PreviewException.class);
    }

}
