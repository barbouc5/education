package com.scholarmba.ai.project.controller;

import com.scholarmba.ai.project.dto.ProjectRequest;
import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.project.model.ProjectConflictException;
import com.scholarmba.ai.project.service.TestProjectService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TestProjectControllerTest {
    private TestProjectService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(TestProjectService.class);
        when(service.createProject(any(ProjectRequest.class))).thenAnswer(invocation -> {
            ProjectRequest request = invocation.getArgument(0);
            Instant now = Instant.now();
            return new TestProject(UUID.randomUUID(), request.technicalKey(), request.name(), request.description(),
                    request.applicationType(), request.active(), false, 1, now, now);
        });
        mvc = MockMvcBuilders.standaloneSetup(new TestProjectController(service))
                .setControllerAdvice(new TestProjectExceptionHandler())
                .build();
    }

    @Test
    void createsProjectFromAngularPayloadAndNormalizesOuterWhitespace() throws Exception {
        mvc.perform(post("/api/test-projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "technicalKey": "application-a ",
                                  "name": "Application A",
                                  "description": "Projet créé depuis EduPilot-test-web",
                                  "applicationType": "WEB",
                                  "active": true,
                                  "configurationVersion": 1
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.technicalKey").value("application-a"))
                .andExpect(jsonPath("$.name").value("Application A"))
                .andExpect(jsonPath("$.robotConfigured").value(false));
    }

    @Test
    void reportsInvalidFieldInsteadOfGenericConfigurationConflict() throws Exception {
        mvc.perform(post("/api/test-projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "technicalKey": "application_a",
                                  "name": "Application A",
                                  "description": "",
                                  "applicationType": "WEB",
                                  "active": true,
                                  "configurationVersion": 1
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PROJECT_DATA_INVALID"))
                .andExpect(jsonPath("$.field").value("technicalKey"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("tirets")));
    }

    @Test
    void reportsTechnicalKeyConflictSeparately() throws Exception {
        reset(service);
        when(service.createProject(any(ProjectRequest.class)))
                .thenThrow(new ProjectConflictException("Identifiant technique déjà utilisé"));

        mvc.perform(post("/api/test-projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "technicalKey": "application-a",
                                  "name": "Application A",
                                  "description": "",
                                  "applicationType": "WEB",
                                  "active": true,
                                  "configurationVersion": 1
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROJECT_TECHNICAL_KEY_CONFLICT"));
    }
}
