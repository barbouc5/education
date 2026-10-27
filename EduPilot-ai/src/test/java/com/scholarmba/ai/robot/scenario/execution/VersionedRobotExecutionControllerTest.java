package com.scholarmba.ai.robot.scenario.execution;

import com.scholarmba.ai.robot.scenario.service.RobotScenarioManagementException;
import com.scholarmba.ai.project.security.ProjectAccessGuard;
import com.scholarmba.ai.robot.preview.PreviewException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class VersionedRobotExecutionControllerTest {
    private final UUID project = UUID.randomUUID();
    private final UUID left = UUID.randomUUID();
    private final UUID right = UUID.randomUUID();

    @Test void compareRequiresTwoValidUuidParameters() throws Exception {
        MockMvc mvc = mvc(mock(VersionedRobotExecutionService.class));
        mvc.perform(get(url()).param("left", left.toString())).andExpect(status().isBadRequest());
        mvc.perform(get(url()).param("left", "not-a-uuid").param("right", right.toString())).andExpect(status().isBadRequest());
    }

    @Test void compareMapsIdenticalIdsTo400AndMissingExecutionTo404() throws Exception {
        VersionedRobotExecutionService service = mock(VersionedRobotExecutionService.class);
        doThrow(new RobotScenarioManagementException("EXECUTION_COMPARISON_INVALID", "distinctes"))
                .when(service).compare(project, left, left);
        doThrow(new RobotScenarioManagementException("EXECUTION_NOT_FOUND", "introuvable"))
                .when(service).compare(project, left, right);
        MockMvc mvc = mvc(service);
        mvc.perform(get(url()).param("left", left.toString()).param("right", left.toString()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("EXECUTION_COMPARISON_INVALID"));
        mvc.perform(get(url()).param("left", left.toString()).param("right", right.toString()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("EXECUTION_NOT_FOUND"));
    }

    @Test void explicitRunnerRejectionIsReturnedAsGatewayErrorInsteadOfGeneric500() throws Exception {
        VersionedRobotExecutionService service = mock(VersionedRobotExecutionService.class);
        UUID environment = UUID.randomUUID();
        doThrow(new com.scholarmba.ai.robot.execution.model.InvalidRobotExecutionException(
                400, "VERIFIED_BUNDLE_REJECTED"))
                .when(service).start(project, left, right, environment, "attempt-1");

        mvc(service).perform(post(urlFor("/scenarios/" + left + "/versions/" + right + "/executions"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"environmentId\":\"" + environment + "\",\"idempotencyKey\":\"attempt-1\"}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("RUNNER_REJECTED_VERIFIED_EXECUTION"))
                .andExpect(jsonPath("$.runnerStatus").value("400"))
                .andExpect(jsonPath("$.runnerCode").value("VERIFIED_BUNDLE_REJECTED"));
    }

    @Test void compareIsReadOnlyGet() throws Exception {
        VersionedRobotExecutionService service = mock(VersionedRobotExecutionService.class);
        when(service.compare(project, left, right)).thenReturn(new RobotExecutionComparison(null, null, List.of(), "Aucune différence persistée."));
        mvc(service).perform(get(url()).param("left", left.toString()).param("right", right.toString())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk()).andExpect(jsonPath("$.differences").isArray());
        verify(service).compare(project, left, right);
    }

    @Test void reportAndRefreshAreDeniedBeforeServiceCanExposeOrFetchReport() throws Exception {
        VersionedRobotExecutionService service = mock(VersionedRobotExecutionService.class);
        ProjectAccessGuard access = mock(ProjectAccessGuard.class);
        org.mockito.Mockito.doThrow(new PreviewException(403, "PROJECT_PERMISSION_DENIED"))
                .when(access).requireAccess(project);
        MockMvc mvc = mvc(service, access);

        mvc.perform(get(urlFor("/robot-executions/" + left + "/reports/report.html")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PROJECT_PERMISSION_DENIED"));
        mvc.perform(post(urlFor("/robot-executions/" + left + "/refresh")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PROJECT_PERMISSION_DENIED"));

        org.mockito.Mockito.verify(service, never()).report(project, left,
                com.scholarmba.ai.robot.execution.model.RobotReportType.REPORT);
        org.mockito.Mockito.verify(service, never()).refresh(project, left);
    }

    @Test void unavailableIdentityFailsClosedWithExistingServiceUnavailableStatus() throws Exception {
        VersionedRobotExecutionService service = mock(VersionedRobotExecutionService.class);
        ProjectAccessGuard access = mock(ProjectAccessGuard.class);
        org.mockito.Mockito.doThrow(new PreviewException(503, "DRAFT_SECURITY_UNAVAILABLE"))
                .when(access).requireAccess(project);
        mvc(service, access).perform(get(urlFor("/robot-executions/" + left + "/reports")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DRAFT_SECURITY_UNAVAILABLE"));
        org.mockito.Mockito.verify(service, never()).reports(project, left);
    }

    @Test void replayReturns201WhenCreatedAnd200WhenIdempotent() throws Exception {
        VersionedRobotExecutionService service = mock(VersionedRobotExecutionService.class);
        var execution = new com.scholarmba.ai.robot.scenario.persistence.StoredRobotExecution(
                UUID.randomUUID(), UUID.randomUUID(), project, UUID.randomUUID(), null,
                com.scholarmba.ai.robot.scenario.persistence.RobotExecutionStatus.STARTING,
                java.time.Instant.now(), null, null, null, null, java.time.Instant.now(), java.time.Instant.now());
        when(service.replay(project, left, "key-created"))
                .thenReturn(new VersionedRobotExecutionService.ReplayResult(execution, true));
        when(service.replay(project, left, "key-retry"))
                .thenReturn(new VersionedRobotExecutionService.ReplayResult(execution, false));
        MockMvc mvc = mvc(service);
        mvc.perform(post(replayUrl()).contentType(MediaType.APPLICATION_JSON).content("{\"idempotencyKey\":\"key-created\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post(replayUrl()).contentType(MediaType.APPLICATION_JSON).content("{\"idempotencyKey\":\"key-retry\"}"))
                .andExpect(status().isOk());
    }

    @Test void replayMapsInvalidBodyAndForbiddenSourceState() throws Exception {
        VersionedRobotExecutionService service = mock(VersionedRobotExecutionService.class);
        doThrow(new RobotScenarioManagementException("EXECUTION_REPLAY_SOURCE_STATE_FORBIDDEN", "interdit"))
                .when(service).replay(project, left, "key");
        MockMvc mvc = mvc(service);
        mvc.perform(post(replayUrl()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(replayUrl()).contentType(MediaType.APPLICATION_JSON).content("{\"idempotencyKey\":\"key\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EXECUTION_REPLAY_SOURCE_STATE_FORBIDDEN"));
    }

    private MockMvc mvc(VersionedRobotExecutionService service) {
        return mvc(service, mock(ProjectAccessGuard.class));
    }
    private MockMvc mvc(VersionedRobotExecutionService service, ProjectAccessGuard access) {
        return MockMvcBuilders.standaloneSetup(new VersionedRobotExecutionController(service, access))
                .setControllerAdvice(new VersionedRobotExecutionExceptionHandler()).build();
    }
    private String urlFor(String suffix) { return "/api/test-projects/" + project + suffix; }
    private String url() { return "/api/test-projects/" + project + "/robot-executions/compare"; }
    private String replayUrl() { return "/api/test-projects/" + project + "/robot-executions/" + left + "/replay"; }
}
