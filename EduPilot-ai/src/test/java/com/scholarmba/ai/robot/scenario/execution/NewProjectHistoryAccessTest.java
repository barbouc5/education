package com.scholarmba.ai.robot.scenario.execution;

import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.preview.PreviewException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class NewProjectHistoryAccessTest {
    private final UUID historical = UUID.randomUUID();
    private final UUID newProject = UUID.randomUUID();

    private LocalDraftSecurity security(String projects) {
        var environment = new MockEnvironment()
                .withProperty("edupilot.security.local-mock.enabled", "true")
                .withProperty("edupilot.security.local-mock.actor-id", UUID.randomUUID().toString())
                .withProperty("edupilot.security.local-mock.projects", projects)
                .withProperty("edupilot.security.local-mock.permissions", "PROJECT_ACCESS");
        environment.setActiveProfiles("local");
        return new LocalDraftSecurity(environment);
    }

    private MockMvc mvc(LocalDraftSecurity security, VersionedRobotExecutionService service) {
        return MockMvcBuilders.standaloneSetup(new VersionedRobotExecutionController(service,
                        new ProjectAccessGuard(security, security)))
                .setControllerAdvice(new VersionedRobotExecutionExceptionHandler())
                .addFilters(new AdminMutationFilter("isolated-test-only")).build();
    }

    @Test void allowedProjectHasAnEmptyHistoryWhileAnUnlistedProjectIsForbiddenBeforeAnyRead() throws Exception {
        var service = mock(VersionedRobotExecutionService.class);
        var security = security(historical.toString());
        when(service.history(eq(historical), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                eq(0), eq(25), eq("queuedAt,desc")))
                .thenReturn(new RobotExecutionHistoryPage(List.of(), 0, 25, 0, "queuedAt,desc"));
        var mvc = mvc(security, service);
        mvc.perform(get("/api/test-projects/{id}/robot-executions", historical))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/test-projects/{id}/robot-executions", newProject))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PROJECT_PERMISSION_DENIED"));
        verify(service, never()).history(eq(newProject), any(), any(), any(), any(), any(), any(), anyInt(), anyInt(), any());
        // No environment or execution is created by either GET.
        verify(service, never()).start(any(), any(), any(), any(), any());
    }

    @Test void anExplicitSecondProjectKeepsHistoricalAccessWithoutGrantingExecutionOrPublication() throws Exception {
        var security = security(historical + "," + newProject);
        var actor = security.currentActor();
        security.require(actor, historical, ProjectAuthorizationService.Permission.PROJECT_ACCESS);
        security.require(actor, newProject, ProjectAuthorizationService.Permission.PROJECT_ACCESS);
        for (UUID project : List.of(historical, newProject)) {
            for (var permission : List.of(ProjectAuthorizationService.Permission.EXECUTE_SCENARIO,
                    ProjectAuthorizationService.Permission.PUBLISH_SCENARIO)) {
                assertThatThrownBy(() -> security.require(actor, project, permission))
                        .isInstanceOf(PreviewException.class).hasMessage("PROJECT_PERMISSION_DENIED");
            }
        }
        assertThatThrownBy(() -> security.require(actor, UUID.randomUUID(), ProjectAuthorizationService.Permission.PROJECT_ACCESS))
                .hasMessage("PROJECT_PERMISSION_DENIED");
    }
}
