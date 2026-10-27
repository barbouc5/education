package com.scholarmba.ai.robot.catalog.certification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.scholarmba.ai.robot.execution.config.RobotRunnerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.net.SocketTimeoutException;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/** Internal, authenticated client. It never accepts an attestation from a browser. */
@Component
public class RunnerCertificationClient {
    private static final Logger LOGGER = LoggerFactory.getLogger(RunnerCertificationClient.class);
    private static final Pattern SAFE_CODE = Pattern.compile("[A-Za-z0-9_-]{1,80}");
    private static final Pattern SAFE_PATH = Pattern.compile("[A-Za-z0-9._/\\[\\]-]{1,160}");
    private static final int MAX_LOGGED_ERRORS = 8;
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
            logReject(projectId, configurationVersion, "authentication", "runner_token_missing");
            throw new CertificationException("RUNNER_TOKEN_MISSING");
        }
        final Map<?, ?> body;
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set("X-Runner-Token", properties.getRunnerToken());
            headers.setContentType(MediaType.APPLICATION_JSON);
            Map<String, Object> request = Map.of("projectId", projectId,
                    "configurationVersion", configurationVersion, "nonce", nonce, "manifest", manifest);
            body = http.exchange(properties.getRunnerUrl() + "/api/resource-certifications",
                    HttpMethod.POST, new HttpEntity<>(request, headers), Map.class).getBody();
        } catch (HttpStatusCodeException exception) {
            int status = exception.getStatusCode().value();
            if (status == 401) {
                logReject(projectId, configurationVersion, "runner_http", "authentication_refused", status);
                throw new CertificationException("RUNNER_AUTHENTICATION_REFUSED", exception);
            }
            if (exception.getStatusCode().is4xxClientError()) {
                logReject(projectId, configurationVersion, "runner_http", "http_4xx", status);
                throw new CertificationException("RUNNER_HTTP_4XX", exception);
            }
            if (exception.getStatusCode().is5xxServerError()) {
                logReject(projectId, configurationVersion, "runner_http", "http_5xx", status);
                throw new CertificationException("RUNNER_HTTP_5XX", exception);
            }
            logReject(projectId, configurationVersion, "runner_http", "unexpected_http_status", status);
            throw new CertificationException("RUNNER_HTTP_ERROR", exception);
        } catch (ResourceAccessException exception) {
            if (hasTimeoutCause(exception)) {
                logReject(projectId, configurationVersion, "runner_transport", "timeout");
                throw new CertificationException("RUNNER_TIMEOUT", exception);
            }
            logReject(projectId, configurationVersion, "runner_transport", "unavailable");
            throw new CertificationException("RUNNER_UNAVAILABLE", exception);
        } catch (RestClientException exception) {
            if (isDeserializationFailure(exception)) {
                logReject(projectId, configurationVersion, "response_deserialization", "http_response_deserialization_failed");
                throw new CertificationException("RUNNER_RESPONSE_DESERIALIZATION_FAILED", exception);
            }
            logReject(projectId, configurationVersion, "runner_transport", "rest_client_failure");
            throw new CertificationException("RUNNER_UNAVAILABLE", exception);
        }

        List<Map<String, String>> reportErrors = reportErrors(body);
        if (!reportErrors.isEmpty()) {
            LOGGER.warn("runner_certification_rejected projectId={} configurationVersion={} step={} reason={} errorCount={} errors={}",
                    projectId, configurationVersion, "physical_report", "report_errors",
                    errorCount(body), reportErrors);
            throw new CertificationException("RUNNER_REPORT_INVALID", safeReportSummary(reportErrors));
        }
        if (body == null || !(body.get("attestation") instanceof Map<?, ?> attestation)) {
            logReject(projectId, configurationVersion, "response_validation", "successful_response_missing_attestation");
            throw new CertificationException("RUNNER_REPORT_INVALID", "Runner response has no attestation");
        }
        try {
            return mapper.convertValue(attestation, RunnerCertification.class);
        } catch (IllegalArgumentException exception) {
            logReject(projectId, configurationVersion, "response_deserialization", "attestation_mapping_failed");
            throw new CertificationException("RUNNER_RESPONSE_DESERIALIZATION_FAILED", exception);
        }
    }

    private List<Map<String, String>> reportErrors(Map<?, ?> body) {
        if (body == null || !(body.get("report") instanceof Map<?, ?> report)
                || !(report.get("errors") instanceof List<?> errors) || errors.isEmpty()) return List.of();
        List<Map<String, String>> safe = new ArrayList<>();
        for (Object item : errors.stream().limit(MAX_LOGGED_ERRORS).toList()) {
            if (!(item instanceof Map<?, ?> issue)) {
                safe.add(Map.of("code", "INVALID_REPORT_ERROR", "path", "unknown"));
                continue;
            }
            safe.add(Map.of("code", safeValue(issue.get("code"), SAFE_CODE, "UNKNOWN_CODE"),
                    "path", safeValue(issue.get("path"), SAFE_PATH, "unknown")));
        }
        return List.copyOf(safe);
    }

    private int errorCount(Map<?, ?> body) {
        Object reportValue = body == null ? null : body.get("report");
        if (!(reportValue instanceof Map<?, ?> report) || !(report.get("errors") instanceof List<?> errors)) return 0;
        return errors.size();
    }

    private String safeReportSummary(List<Map<String, String>> errors) {
        return errors.stream().map(error -> error.get("code") + "@" + error.get("path"))
                .collect(java.util.stream.Collectors.joining("; "));
    }

    private String safeValue(Object value, Pattern allowed, String fallback) {
        if (!(value instanceof String text)) return fallback;
        String candidate = text.strip();
        return allowed.matcher(candidate).matches() ? candidate : fallback;
    }

    private boolean isDeserializationFailure(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof HttpMessageNotReadableException
                    || current instanceof HttpMessageConversionException
                    || current instanceof JsonProcessingException) return true;
        }
        return false;
    }

    private void logReject(UUID projectId, long configurationVersion, String step, String reason) {
        LOGGER.warn("runner_certification_rejected projectId={} configurationVersion={} step={} reason={}",
                projectId, configurationVersion, step, reason);
    }

    private void logReject(UUID projectId, long configurationVersion, String step, String reason, int httpStatus) {
        LOGGER.warn("runner_certification_rejected projectId={} configurationVersion={} step={} reason={} httpStatus={}",
                projectId, configurationVersion, step, reason, httpStatus);
    }

    private boolean hasTimeoutCause(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof SocketTimeoutException) return true;
        }
        return false;
    }
}
