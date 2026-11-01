package com.scholarmba.ai.project.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.project.dto.EnvironmentRequest;
import com.scholarmba.ai.project.model.TestEnvironment;
import com.scholarmba.ai.project.security.ProjectAccessGuard;
import com.scholarmba.ai.project.service.TestProjectService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class EnvironmentCreationContractTest {
    private final UUID project = UUID.randomUUID();
    private final TestProjectService service = mock(TestProjectService.class);
    private MockMvc mvc;

    @BeforeEach void setup() {
        mvc = MockMvcBuilders.standaloneSetup(new TestProjectController(service, mock(ProjectAccessGuard.class)))
                .setControllerAdvice(new TestProjectExceptionHandler()).build();
    }

    private String body(String runnerUrl) throws Exception {
        var body = new LinkedHashMap<String, Object>();
        body.put("code", "LOCAL"); body.put("name", "Recette");
        body.put("browserBaseUrl", "https://application.example.test");
        body.put("runnerBaseUrl", runnerUrl); body.put("active", true);
        return new ObjectMapper().writeValueAsString(body);
    }

    @ParameterizedTest @NullAndEmptySource @ValueSource(strings = {"   "})
    void blankRunnerTargetIsAFieldErrorWithoutCallingService(String runnerUrl) throws Exception {
        mvc.perform(post("/api/test-projects/{id}/environments", project)
                        .contentType(MediaType.APPLICATION_JSON).content(body(runnerUrl)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PROJECT_DATA_INVALID"))
                .andExpect(jsonPath("$.field").value("runnerBaseUrl"))
                .andExpect(jsonPath("$.message").isNotEmpty());
        verifyNoInteractions(service);
    }

    @Test void validTargetIsMappedToTheEnvironmentDtoWithoutReplacingItWithRunnerApiUrl() throws Exception {
        when(service.createEnvironment(eq(project), any())).thenAnswer(invocation -> {
            EnvironmentRequest request = invocation.getArgument(1);
            assertThat(request.runnerBaseUrl()).isEqualTo("http://web");
            return new TestEnvironment(UUID.randomUUID(), project, request.code(), request.name(),
                    request.browserBaseUrl(), request.runnerBaseUrl(), request.active(), Instant.now(), Instant.now());
        });
        mvc.perform(post("/api/test-projects/{id}/environments", project)
                        .contentType(MediaType.APPLICATION_JSON).content(body("http://web")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.projectId").value(project.toString()))
                .andExpect(jsonPath("$.runnerBaseUrl").value("http://web"))
                .andExpect(jsonPath("$.browserBaseUrl").value("https://application.example.test"));
        verify(service).createEnvironment(eq(project), any());
    }
}
