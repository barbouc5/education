package com.scholarmba.ai.robot.execution.client;

import com.scholarmba.ai.robot.execution.config.RobotRunnerProperties;
import com.scholarmba.ai.robot.execution.model.InvalidRobotExecutionException;
import com.scholarmba.ai.robot.execution.model.RobotExecutionNotFoundException;
import com.scholarmba.ai.robot.execution.model.RobotReportType;
import com.scholarmba.ai.robot.execution.model.RobotRunnerTimeoutException;
import com.scholarmba.ai.robot.execution.model.RobotRunnerUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.SocketTimeoutException;
import java.util.UUID;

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
