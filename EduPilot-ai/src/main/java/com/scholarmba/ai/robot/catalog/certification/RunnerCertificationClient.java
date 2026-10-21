package com.scholarmba.ai.robot.catalog.certification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.execution.config.RobotRunnerProperties;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.net.SocketTimeoutException;
import java.util.Map;
import java.util.UUID;

/** Internal, authenticated client. It never accepts an attestation from a browser. */
@Component
public class RunnerCertificationClient {
    private final RestTemplate http;
    private final RobotRunnerProperties properties;
    private final ObjectMapper mapper;

    @Autowired
    public RunnerCertificationClient(RestTemplateBuilder builder, RobotRunnerProperties properties, ObjectMapper mapper) {
        this(builder.setConnectTimeout(properties.getConnectTimeout())
                .setReadTimeout(properties.getReadTimeout()).build(), properties, mapper);
    }

    RunnerCertificationClient(RestTemplate http, RobotRunnerProperties properties, ObjectMapper mapper) {
        this.http = http;
        this.properties = properties;
        this.mapper = mapper;
    }

    public RunnerCertification certify(UUID projectId, long configurationVersion, String nonce, Object manifest) {
        if (properties.getRunnerToken() == null || properties.getRunnerToken().isBlank()) {
            throw new CertificationException("RUNNER_TOKEN_MISSING");
        }
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set("X-Runner-Token", properties.getRunnerToken());
            headers.setContentType(MediaType.APPLICATION_JSON);
            Map<String, Object> request = Map.of("projectId", projectId,
                    "configurationVersion", configurationVersion, "nonce", nonce, "manifest", manifest);
            Map<?, ?> body = http.exchange(properties.getRunnerUrl() + "/api/resource-certifications",
                    HttpMethod.POST, new HttpEntity<>(request, headers), Map.class).getBody();
            if (body == null || !(body.get("attestation") instanceof Map<?, ?> attestation)) {
                throw new CertificationException("RUNNER_REPORT_INVALID");
            }
            return mapper.convertValue(attestation, RunnerCertification.class);
        } catch (HttpClientErrorException exception) {
            if (exception.getStatusCode().value() == 401) {
                throw new CertificationException("RUNNER_AUTHENTICATION_REFUSED", exception);
            }
            throw new CertificationException("RUNNER_REPORT_INVALID", exception);
        } catch (HttpStatusCodeException exception) {
            throw new CertificationException("RUNNER_REPORT_INVALID", exception);
        } catch (ResourceAccessException exception) {
            if (hasTimeoutCause(exception)) throw new CertificationException("RUNNER_TIMEOUT", exception);
            throw new CertificationException("RUNNER_UNAVAILABLE", exception);
        } catch (CertificationException exception) {
            throw exception;
        } catch (RestClientException | IllegalArgumentException exception) {
            throw new CertificationException("RUNNER_UNAVAILABLE", exception);
        }
    }

    private boolean hasTimeoutCause(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof SocketTimeoutException) return true;
        }
        return false;
    }
}
