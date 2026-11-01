package com.scholarmba.ai.robot.execution.controller;

import com.scholarmba.ai.robot.execution.dto.RobotExecutionResponse;
import com.scholarmba.ai.robot.execution.model.RobotExecutionStatus;
import com.scholarmba.ai.robot.execution.model.RobotReport;
import com.scholarmba.ai.robot.execution.model.RobotReportType;
import com.scholarmba.ai.robot.execution.model.RobotRunnerUnavailableException;
import com.scholarmba.ai.robot.execution.service.RobotExecutionService;
import com.scholarmba.ai.project.model.TestEnvironment;
import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.project.service.TestProjectService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RobotExecutionControllerTest {

    private RobotExecutionService service;
    private TestProjectService projectService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        service = mock(RobotExecutionService.class);
        projectService = mock(TestProjectService.class);
        UUID projectId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID environmentId = UUID.fromString("00000000-0000-0000-0000-000000000101");
        Instant now = Instant.now();
        when(projectService.resolveContext(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(true))).thenReturn(new TestProjectService.ProjectEnvironmentContext(
                new TestProject(projectId, "edupilot", "EduPilot", null, "WEB", true, true, 1, 1, now, now),
                new TestEnvironment(environmentId, projectId, "LOCAL", "Local", "http://localhost:4200",
                        "http://web", true, now, now)
        ));
        mockMvc = MockMvcBuilders.standaloneSetup(new RobotExecutionController(service, projectService))
                .setControllerAdvice(new RobotExecutionExceptionHandler())
                .build();
    }

    @Test
    void startsExecutionWithHttp202AndGetsItsStatus() throws Exception {
        UUID id = UUID.randomUUID();
        RobotExecutionResponse response = response(id, RobotExecutionStatus.QUEUED);
        when(service.start(null, "demo.robot", "http://web")).thenReturn(response);
        when(service.get(id)).thenReturn(response);

        mockMvc.perform(post("/api/robot-executions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"suite\":\"demo.robot\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.status").value("QUEUED"));

        mockMvc.perform(get("/api/robot-executions/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suite").value("demo.robot"));
    }

    @Test
    void returnsWhitelistedReportWithExpectedMediaType() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.report(id, RobotReportType.REPORT))
                .thenReturn(new RobotReport("<html>ok</html>".getBytes(), RobotReportType.REPORT));

        mockMvc.perform(get("/api/robot-executions/{id}/reports/report.html", id))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(header().string("Content-Disposition", "inline; filename=\"report.html\""))
                .andExpect(content().string("<html>ok</html>"));
    }

    @Test
    void rejectsInvalidSuiteAndReportType() throws Exception {
        mockMvc.perform(post("/api/robot-executions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"suite\":\"../secret.robot\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ROBOT_EXECUTION"));

        mockMvc.perform(get("/api/robot-executions/{id}/reports/../secret.txt", UUID.randomUUID()))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/robot-executions/{id}/reports/secret.txt", UUID.randomUUID()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ROBOT_EXECUTION"));
    }

    @Test
    void neverExposesRunnerExceptionDetails() throws Exception {
        when(service.start(null, "demo.robot", "http://web"))
                .thenThrow(new RobotRunnerUnavailableException("token=secret et url interne"));

        mockMvc.perform(post("/api/robot-executions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"suite\":\"demo.robot\"}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("ROBOT_RUNNER_UNAVAILABLE"))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("secret")
                )));
    }

    private RobotExecutionResponse response(UUID id, RobotExecutionStatus status) {
        return new RobotExecutionResponse(
                id,
                "demo.robot",
                status,
                Instant.parse("2026-10-13T12:00:00Z"),
                null,
                null,
                null,
                "Execution en attente"
        );
    }
}
