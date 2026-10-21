package com.scholarmba.ai.robot.catalog.certification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.execution.config.RobotRunnerProperties;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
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
