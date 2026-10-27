package com.scholarmba.ai.robot.catalog.certification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.execution.config.RobotRunnerProperties;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClientException;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.SocketTimeoutException;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RunnerCertificationClientTest {
    @Test void mapsRunnerAuthenticationAndAvailabilityFailuresWithoutLeakingToken() {
        RestTemplate http = mock(RestTemplate.class);
        RobotRunnerProperties properties = properties();
        RunnerCertificationClient client = new RunnerCertificationClient(http, properties, new ObjectMapper());
        when(http.exchange(any(String.class), any(), any(), eq(Map.class)))
                .thenThrow(new HttpClientErrorException(HttpStatus.UNAUTHORIZED));
        assertCode(() -> client.certify(UUID.randomUUID(), 1, "a".repeat(32), Map.of()), "RUNNER_AUTHENTICATION_REFUSED");
        when(http.exchange(any(String.class), any(), any(), eq(Map.class)))
                .thenThrow(new ResourceAccessException("timeout", new SocketTimeoutException()));
        assertCode(() -> client.certify(UUID.randomUUID(), 1, "a".repeat(32), Map.of()), "RUNNER_TIMEOUT");
    }

    @Test void rejectsMissingAttestationAndMissingRunnerToken() {
        RestTemplate http = mock(RestTemplate.class);
        RobotRunnerProperties properties = properties();
        RunnerCertificationClient client = new RunnerCertificationClient(http, properties, new ObjectMapper());
        when(http.exchange(any(String.class), any(), any(), eq(Map.class)))
                .thenReturn(ResponseEntity.ok(Map.of("report", Map.of("valid", false))));
        assertCode(() -> client.certify(UUID.randomUUID(), 1, "a".repeat(32), Map.of()), "RUNNER_REPORT_INVALID");
        properties.setRunnerToken("");
        assertCode(() -> client.certify(UUID.randomUUID(), 1, "a".repeat(32), Map.of()), "RUNNER_TOKEN_MISSING");
    }

    @Test void preservesPhysicalVerificationDiagnosticsForTheLocalPreparationFlow() {
        RestTemplate http = mock(RestTemplate.class);
        RunnerCertificationClient client = new RunnerCertificationClient(http, properties(), new ObjectMapper());
        when(http.exchange(any(String.class), any(), any(), eq(Map.class))).thenReturn(ResponseEntity.ok(Map.of(
                "report", Map.of("valid", false, "errors", java.util.List.of(Map.of(
                        "code", "RESOURCE_IMPORT_NOT_ALLOWED", "path", "common.robot", "message", "Import absent du manifeste"))))));
        assertThatThrownBy(() -> client.certify(UUID.randomUUID(), 1, "nonce", Map.of()))
                .isInstanceOf(CertificationException.class)
                .hasMessageContaining("RESOURCE_IMPORT_NOT_ALLOWED")
                .hasMessageContaining("common.robot");
    }

    @Test void distinguishesRunnerClientAndServerHttpFailures() {
        RestTemplate http = mock(RestTemplate.class);
        RunnerCertificationClient client = new RunnerCertificationClient(http, properties(), new ObjectMapper());
        when(http.exchange(any(String.class), any(), any(), eq(Map.class)))
                .thenThrow(new HttpClientErrorException(HttpStatus.BAD_REQUEST));
        assertCode(() -> client.certify(UUID.randomUUID(), 16, "nonce", Map.of()), "RUNNER_HTTP_4XX");

        when(http.exchange(any(String.class), any(), any(), eq(Map.class)))
                .thenThrow(new HttpServerErrorException(HttpStatus.BAD_GATEWAY));
        assertCode(() -> client.certify(UUID.randomUUID(), 16, "nonce", Map.of()), "RUNNER_HTTP_5XX");
    }

    @Test void distinguishesResponseDeserializationFailureFromInvalidReport() {
        RestTemplate http = mock(RestTemplate.class);
        RunnerCertificationClient client = new RunnerCertificationClient(http, properties(), new ObjectMapper());
        when(http.exchange(any(String.class), any(), any(), eq(Map.class)))
                .thenThrow(new RestClientException("response conversion failed", new JsonProcessingException("bad json") { }));
        assertCode(() -> client.certify(UUID.randomUUID(), 16, "nonce", Map.of()),
                "RUNNER_RESPONSE_DESERIALIZATION_FAILED");
    }

    @Test void reportsBoundedSafeRunnerErrorCodesAndPaths() {
        RestTemplate http = mock(RestTemplate.class);
        RunnerCertificationClient client = new RunnerCertificationClient(http, properties(), new ObjectMapper());
        when(http.exchange(any(String.class), any(), any(), eq(Map.class))).thenReturn(ResponseEntity.ok(Map.of(
                "report", Map.of("errors", java.util.List.of(Map.of("code", "RESOURCE_SHA256_MISMATCH",
                        "path", "common.robot", "message", "sensitive report detail"))))));
        assertThatThrownBy(() -> client.certify(UUID.randomUUID(), 16, "nonce", Map.of()))
                .isInstanceOf(CertificationException.class)
                .hasMessageContaining("RESOURCE_SHA256_MISMATCH")
                .hasMessageContaining("common.robot")
                .hasMessageNotContaining("sensitive report detail");
    }

    private RobotRunnerProperties properties() {
        RobotRunnerProperties properties = new RobotRunnerProperties();
        properties.setRunnerUrl("http://runner");
        properties.setRunnerToken("not-a-secret-in-test");
        return properties;
    }

    private void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable action, String code) {
        assertThatThrownBy(action).isInstanceOf(CertificationException.class).extracting("code").isEqualTo(code);
    }
}
