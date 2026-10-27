package com.scholarmba.ai.robot.execution.client;

import com.scholarmba.ai.robot.execution.config.RobotRunnerProperties;
import com.scholarmba.ai.robot.execution.model.InvalidRobotExecutionException;
import com.scholarmba.ai.robot.execution.model.RobotExecutionNotFoundException;
import com.scholarmba.ai.robot.execution.model.RobotReportType;
import com.scholarmba.ai.robot.execution.model.RobotRunnerTimeoutException;
import com.scholarmba.ai.robot.execution.model.RobotRunnerUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.SocketTimeoutException;
import java.util.UUID;
import java.util.stream.Collectors;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.execution.dto.VerifiedRobotExecutionRequest;
import com.scholarmba.ai.robot.execution.dto.VerifiedRobotExecutionSpec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import org.slf4j.LoggerFactory;

class RestTemplateRobotRunnerClientTest {

    private static final String TOKEN = "secret-token-never-exposed";
    private RestTemplateRobotRunnerClient client;
    private MockRestServiceServer server;

    @BeforeEach
    void setUp() {
        RestTemplate restTemplate = new RestTemplate();
        server = MockRestServiceServer.bindTo(restTemplate).build();
        RobotRunnerProperties properties = new RobotRunnerProperties();
        properties.setRunnerUrl("http://runner.test:8090");
        properties.setRunnerToken(TOKEN);
        client = new RestTemplateRobotRunnerClient(restTemplate, properties);
    }

    @Test
    void startsExecutionAndAutomaticallySendsToken() {
        server.expect(once(), requestTo("http://runner.test:8090/api/executions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(RestTemplateRobotRunnerClient.TOKEN_HEADER, TOKEN))
                .andExpect(content().json("{\"suite\":\"demo.robot\",\"baseUrl\":\"http://web\"}"))
                .andRespond(withSuccess(responseJson(), MediaType.APPLICATION_JSON));

        var response = client.start("demo.robot", "http://web");

        assertThat(response.status().name()).isEqualTo("QUEUED");
        assertThat(response.suite()).isEqualTo("demo.robot");
        server.verify();
    }

    @Test
    void signsShortLivedVerifiedExecutionForTheAdditiveEndpoint() {
        UUID authorization = UUID.randomUUID();
        var specification = new VerifiedRobotExecutionSpec(authorization, "scenario.robot", "a".repeat(64), 42,
                java.util.List.of(new VerifiedRobotExecutionSpec.ResourceExpectation("common.robot", "b".repeat(64))),
                "sha256:" + "f".repeat(64), "http://web");
        server.expect(once(), requestTo("http://runner.test:8090/api/executions/verified"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(RestTemplateRobotRunnerClient.TOKEN_HEADER, TOKEN))
                .andExpect(request -> {
                    var body = new ObjectMapper().findAndRegisterModules().readValue(
                            ((org.springframework.mock.http.client.MockClientHttpRequest) request).getBodyAsBytes(),
                            VerifiedRobotExecutionRequest.class);
                    assertThat(body.authorizationId()).isEqualTo(authorization);
                    assertThat(body.expiresAt()).isAfter(body.issuedAt());
                    assertThat(body.signature()).isEqualTo(VerifiedRequestSignature.sign(
                            new VerifiedRobotExecutionRequest(body.schemaVersion(), body.authorizationId(), body.issuedAt(),
                                    body.expiresAt(), body.suiteReference(), body.suiteSha256(), body.suiteBytes(),
                                    body.resources(), body.imageDigest(), body.baseUrl(), ""), TOKEN));
                })
                .andRespond(withSuccess(responseJson(), MediaType.APPLICATION_JSON));

        assertThat(client.startVerified(specification).status().name()).isEqualTo("QUEUED");
        server.verify();
    }

    @Test
    void preservesRunner400CodeAndLogsVerifiedPayloadWithSignatureAndTokenRedacted() {
        UUID authorization = UUID.randomUUID();
        var specification = new VerifiedRobotExecutionSpec(authorization, "scenario-123.robot", "a".repeat(64), 42,
                java.util.List.of(new VerifiedRobotExecutionSpec.ResourceExpectation("common.robot", "b".repeat(64))),
                "sha256:" + "f".repeat(64), "http://web");
        server.expect(once(), requestTo("http://runner.test:8090/api/executions/verified"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withBadRequest().contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":\"VERIFIED_BUNDLE_REJECTED\",\"message\":\"private runner detail\"}"));

        Logger logger = (Logger) LoggerFactory.getLogger(RestTemplateRobotRunnerClient.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThatThrownBy(() -> client.startVerified(specification))
                    .isInstanceOfSatisfying(InvalidRobotExecutionException.class, exception -> {
                        assertThat(exception.runnerStatus()).isEqualTo(400);
                        assertThat(exception.runnerCode()).isEqualTo("VERIFIED_BUNDLE_REJECTED");
                        assertThat(exception).hasMessageNotContaining(TOKEN)
                                .hasMessageNotContaining("private runner detail");
                    });
        } finally {
            logger.detachAppender(appender);
        }

        String logs = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.joining("\n"));
        assertThat(logs).contains("status=400", "code=VERIFIED_BUNDLE_REJECTED", authorization.toString(),
                "scenario-123.robot", "signature=<redacted>", "common.robot");
        assertThat(logs).doesNotContain(TOKEN, "private runner detail");
        server.verify();
    }

    @Test
    void retrievesExecutionAndHtmlReport() {
        UUID id = UUID.fromString("5dd52bd4-187c-44b4-bb66-45ca1723b75f");
        server.expect(requestTo("http://runner.test:8090/api/executions/" + id))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(RestTemplateRobotRunnerClient.TOKEN_HEADER, TOKEN))
                .andRespond(withSuccess(responseJson(), MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://runner.test:8090/api/executions/" + id + "/reports/report.html"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(RestTemplateRobotRunnerClient.TOKEN_HEADER, TOKEN))
                .andRespond(withSuccess("<html>rapport</html>", MediaType.TEXT_HTML));

        assertThat(client.get(id).id()).isEqualTo(id);
        assertThat(new String(client.report(id, RobotReportType.REPORT).content()))
                .contains("rapport");
        server.verify();
    }

    @Test
    void mapsRunner400And404() {
        server.expect(requestTo("http://runner.test:8090/api/executions"))
                .andRespond(withBadRequest().body("detail interne runner"));
        UUID id = UUID.randomUUID();
        server.expect(requestTo("http://runner.test:8090/api/executions/" + id))
                .andRespond(withStatus(org.springframework.http.HttpStatus.NOT_FOUND)
                        .body("detail interne runner"));

        assertThatThrownBy(() -> client.start("demo.robot", "http://web"))
                .isInstanceOf(InvalidRobotExecutionException.class)
                .hasMessageNotContaining("detail interne runner");
        assertThatThrownBy(() -> client.get(id))
                .isInstanceOf(RobotExecutionNotFoundException.class)
                .hasMessageNotContaining("detail interne runner");
        server.verify();
    }

    @Test
    void hidesTokenAndRunnerDetailsFor401And500() {
        server.expect(requestTo("http://runner.test:8090/api/executions"))
                .andRespond(withStatus(org.springframework.http.HttpStatus.UNAUTHORIZED)
                        .body("token attendu: " + TOKEN));
        server.expect(requestTo("http://runner.test:8090/api/executions"))
                .andRespond(withServerError().body("stack trace privee"));

        assertSafeUnavailable(() -> client.start("demo.robot", "http://web"));
        assertSafeUnavailable(() -> client.start("demo.robot", "http://web"));
        server.verify();
    }

    @Test
    void mapsNetworkFailureAndTimeoutWithoutSecretLeak() {
        server.expect(requestTo("http://runner.test:8090/api/executions"))
                .andRespond(request -> {
                    throw new ResourceAccessException("adresse privee", new java.net.ConnectException());
                });
        server.expect(requestTo("http://runner.test:8090/api/executions"))
                .andRespond(request -> {
                    throw new ResourceAccessException("timeout prive", new SocketTimeoutException());
                });

        assertSafeUnavailable(() -> client.start("demo.robot", "http://web"));
        assertThatThrownBy(() -> client.start("demo.robot", "http://web"))
                .isInstanceOf(RobotRunnerTimeoutException.class)
                .hasMessageNotContaining(TOKEN)
                .hasMessageNotContaining("timeout prive");
        server.verify();
    }

    private void assertSafeUnavailable(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(RobotRunnerUnavailableException.class)
                .hasMessageNotContaining(TOKEN)
                .hasMessageNotContaining("stack trace privee");
    }

    private String responseJson() {
        return """
                {
                  "id":"5dd52bd4-187c-44b4-bb66-45ca1723b75f",
                  "suite":"demo.robot",
                  "status":"QUEUED",
                  "queuedAt":"2026-10-13T12:00:00Z",
                  "startedAt":null,
                  "finishedAt":null,
                  "exitCode":null,
                  "message":"Execution en attente"
                }
                """;
    }
}
