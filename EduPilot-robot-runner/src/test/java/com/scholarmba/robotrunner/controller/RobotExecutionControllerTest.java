package com.scholarmba.robotrunner.controller;

import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.config.SharedTokenAuthenticationFilter;
import com.scholarmba.robotrunner.model.ExecutionResponse;
import com.scholarmba.robotrunner.model.ExecutionStatus;
import com.scholarmba.robotrunner.model.ReportType;
import com.scholarmba.robotrunner.service.RobotExecutionService;
import com.scholarmba.robotrunner.service.ResourceVerificationService;
import com.scholarmba.robotrunner.service.ResourceCertificationService;
import com.scholarmba.robotrunner.model.ResourceVerificationReport;
import com.scholarmba.robotrunner.model.VerifiedExecutionRequest;
import com.scholarmba.robotrunner.service.VerifiedBundleException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RobotExecutionControllerTest {

    private static final String TOKEN = "unit-test-token";
    private RobotExecutionService service;
    private ResourceVerificationService verificationService;
    private ResourceCertificationService certificationService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        service = mock(RobotExecutionService.class);
        verificationService = mock(ResourceVerificationService.class);
        certificationService = mock(ResourceCertificationService.class);
        RobotRunnerProperties properties = new RobotRunnerProperties();
        properties.setAuthToken(TOKEN);
        mockMvc = MockMvcBuilders.standaloneSetup(new RobotExecutionController(service), new ResourceVerificationController(verificationService, certificationService), new ResourceCertificationController(certificationService))
                .setControllerAdvice(new RunnerExceptionHandler())
                .addFilters(new SharedTokenAuthenticationFilter(properties))
                .build();
    }

    @Test
    void rejectsMissingOrInvalidAuthentication() throws Exception {
        mockMvc.perform(get("/api/executions/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mockMvc.perform(get("/api/executions/" + UUID.randomUUID())
                        .header(SharedTokenAuthenticationFilter.TOKEN_HEADER, "wrong"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/executions/verified")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void startsExecutionAsynchronouslyWithHttp202() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.start("demo.robot", "http://web")).thenReturn(new ExecutionResponse(
                id, "demo.robot", ExecutionStatus.QUEUED, Instant.now(), null, null, null,
                "Execution en attente"
        ));

        mockMvc.perform(post("/api/executions")
                        .header(SharedTokenAuthenticationFilter.TOKEN_HEADER, TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"suite\":\"demo.robot\",\"baseUrl\":\"http://web\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.status").value("QUEUED"));
        verify(service).start("demo.robot", "http://web");
    }

    @Test
    void returnsStructuredBadRequestWhenVerifiedBundleIsRejectedBeforeQueueing() throws Exception {
        when(service.startVerified(any(VerifiedExecutionRequest.class))).thenThrow(
                new VerifiedBundleException("suite_capture", "FILE_DIGEST_MISMATCH", "Verified file digest mismatch"));
        String request = """
                {"schemaVersion":1,"authorizationId":"%s","issuedAt":"2026-10-24T05:00:00Z",
                 "expiresAt":"2026-10-24T05:00:30Z","suiteReference":"scenario.robot",
                 "suiteSha256":"%s","suiteBytes":265,
                 "resources":[{"relativePath":"common.robot","sha256":"%s"}],
                 "imageDigest":"sha256:%s","baseUrl":"http://web","signature":"%s"}
                """.formatted(UUID.randomUUID(), "a".repeat(64), "b".repeat(64), "f".repeat(64), "c".repeat(64));

        mockMvc.perform(post("/api/executions/verified")
                        .header(SharedTokenAuthenticationFilter.TOKEN_HEADER, TOKEN)
                        .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VERIFIED_BUNDLE_REJECTED"));
    }

    @Test
    void servesOnlyAWhitelistedReportType() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.report(id, ReportType.LOG)).thenReturn(new ByteArrayResource("log".getBytes()));

        mockMvc.perform(get("/api/executions/{id}/reports/log.html", id)
                        .header(SharedTokenAuthenticationFilter.TOKEN_HEADER, TOKEN))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(header().string("Content-Disposition", "inline; filename=\"log.html\""))
                .andExpect(content().string("log"));

        mockMvc.perform(get("/api/executions/{id}/reports/secret.txt", id)
                        .header(SharedTokenAuthenticationFilter.TOKEN_HEADER, TOKEN))
                .andExpect(status().isBadRequest());
    }

    @Test
    void verifiesResourcesOnlyWithRunnerAuthenticationAndReturnsStructuredReport() throws Exception {
        when(verificationService.verify(any())).thenReturn(new ResourceVerificationReport(true,
                java.util.List.of(new ResourceVerificationReport.VerifiedResource("common.robot", "a".repeat(64))),
                java.util.List.of(new ResourceVerificationReport.VerifiedKeyword("Aller a la page EduPilot", true, java.util.List.of("path"))),
                java.util.List.of()));
        String request = """
                {"resources":[{"relativePath":"common.robot"}],"keywords":[
                  {"name":"Aller a la page EduPilot","arguments":[{"name":"path"}]}]}
                """;
        mockMvc.perform(post("/api/resource-verifications")
                        .header(SharedTokenAuthenticationFilter.TOKEN_HEADER, TOKEN)
                        .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isOk()).andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.resources[0].sha256").value("a".repeat(64)));
        mockMvc.perform(post("/api/resource-verifications").contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isUnauthorized());
    }
}
