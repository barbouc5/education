package com.scholarmba.ai.robot.scenario.execution;

import com.scholarmba.ai.robot.scenario.service.RobotScenarioManagementException;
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

    @Test void compareIsReadOnlyGet() throws Exception {
        VersionedRobotExecutionService service = mock(VersionedRobotExecutionService.class);
        when(service.compare(project, left, right)).thenReturn(new RobotExecutionComparison(null, null, List.of(), "Aucune différence persistée."));
        mvc(service).perform(get(url()).param("left", left.toString()).param("right", right.toString())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk()).andExpect(jsonPath("$.differences").isArray());
        verify(service).compare(project, left, right);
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
        return MockMvcBuilders.standaloneSetup(new VersionedRobotExecutionController(service))
                .setControllerAdvice(new VersionedRobotExecutionExceptionHandler()).build();
    }
    private String url() { return "/api/test-projects/" + project + "/robot-executions/compare"; }
    private String replayUrl() { return "/api/test-projects/" + project + "/robot-executions/" + left + "/replay"; }
}
