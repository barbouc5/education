package com.scholarmba.ai.robot.execution.client;

import com.scholarmba.ai.robot.execution.config.RobotRunnerProperties;
import com.scholarmba.ai.robot.execution.dto.RobotExecutionResponse;
import com.scholarmba.ai.robot.execution.dto.VerifiedRobotExecutionRequest;
import com.scholarmba.ai.robot.execution.dto.VerifiedRobotExecutionSpec;
import com.scholarmba.ai.robot.execution.model.InvalidRobotExecutionException;
import com.scholarmba.ai.robot.execution.model.RobotExecutionNotFoundException;
import com.scholarmba.ai.robot.execution.model.RobotReport;
import com.scholarmba.ai.robot.execution.model.RobotReportType;
import com.scholarmba.ai.robot.execution.model.RobotRunnerTimeoutException;
import com.scholarmba.ai.robot.execution.model.RobotRunnerUnavailableException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.SocketTimeoutException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class RestTemplateRobotRunnerClient implements RobotRunnerClient {

    private static final Logger log = LoggerFactory.getLogger(RestTemplateRobotRunnerClient.class);
    private static final Pattern ERROR_CODE = Pattern.compile("\\\"code\\\"\\s*:\\s*\\\"([A-Z0-9_]{1,80})\\\"");
    static final String TOKEN_HEADER = "X-Runner-Token";

    private final RestTemplate restTemplate;
    private final RobotRunnerProperties properties;

    @Autowired
    public RestTemplateRobotRunnerClient(
            RestTemplateBuilder restTemplateBuilder,
            RobotRunnerProperties properties
    ) {
        this(
                restTemplateBuilder
                        .setConnectTimeout(properties.getConnectTimeout())
                        .setReadTimeout(properties.getReadTimeout())
                        .build(),
                properties
        );
    }

    RestTemplateRobotRunnerClient(RestTemplate restTemplate, RobotRunnerProperties properties) {
        this.restTemplate = restTemplate;
        this.properties = properties;
    }

    @Override
    public RobotExecutionResponse start(String suite, String baseUrl) {
        return exchange(
                HttpMethod.POST,
                executionUri(),
                new HttpEntity<>(Map.of("suite", suite, "baseUrl", baseUrl), headers()),
                RobotExecutionResponse.class
        ).getBody();
    }

    @Override
    public RobotExecutionResponse startVerified(VerifiedRobotExecutionSpec specification) {
        String token = requireToken();
        Instant issuedAt = Instant.now();
        Instant expiresAt = issuedAt.plus(properties.getVerifiedAuthorizationTtl());
        if (specification.validUntil() == null || !specification.validUntil().isAfter(issuedAt))
            throw new IllegalArgumentException("Verified admission expired");
        if (specification.validUntil().isBefore(expiresAt)) expiresAt = specification.validUntil();
        var unsigned = new VerifiedRobotExecutionRequest(1, specification.authorizationId(), issuedAt,
                expiresAt, specification.suiteReference(),
                specification.suiteSha256(), specification.suiteBytes(), specification.resources(),
                specification.imageDigest(), specification.baseUrl(), "");
        var signed = new VerifiedRobotExecutionRequest(unsigned.schemaVersion(), unsigned.authorizationId(),
                unsigned.issuedAt(), unsigned.expiresAt(), unsigned.suiteReference(), unsigned.suiteSha256(),
                unsigned.suiteBytes(), unsigned.resources(), unsigned.imageDigest(), unsigned.baseUrl(),
                VerifiedRequestSignature.sign(unsigned, token));
        try {
            return exchange(HttpMethod.POST, executionUri("verified"), new HttpEntity<>(signed, headers()),
                    RobotExecutionResponse.class).getBody();
        } catch (InvalidRobotExecutionException rejection) {
            log.warn("robot_runner_verified_rejected status={} code={} payload={}", rejection.runnerStatus(),
                    rejection.runnerCode(), safePayload(signed));
            throw rejection;
        }
    }

    @Override
    public RobotExecutionResponse get(UUID id) {
        return exchange(
                HttpMethod.GET,
                executionUri(id.toString()),
                new HttpEntity<>(headers()),
                RobotExecutionResponse.class
        ).getBody();
    }

    @Override
    public RobotReport report(UUID id, RobotReportType type) {
        ResponseEntity<byte[]> response = exchange(
                HttpMethod.GET,
                executionUri(id.toString(), "reports", type.fileName()),
                new HttpEntity<>(headers()),
                byte[].class
        );
        byte[] body = response.getBody();
        if (body == null) {
            throw new RobotRunnerUnavailableException("Le Runner a retourne un rapport vide");
        }
        return new RobotReport(body, type);
    }

    private HttpHeaders headers() {
        String token = requireToken();
        HttpHeaders headers = new HttpHeaders();
        headers.set(TOKEN_HEADER, token);
        headers.setAccept(java.util.List.of(MediaType.APPLICATION_JSON, MediaType.ALL));
        return headers;
    }

    private String requireToken() {
        String token = properties.getRunnerToken();
        if (token == null || token.isBlank()) throw new RobotRunnerUnavailableException("Le jeton du Runner n est pas configure");
        return token;
    }

    private String executionUri(String... segments) {
        UriComponentsBuilder builder = UriComponentsBuilder
                .fromUriString(properties.getRunnerUrl())
                .pathSegment("api", "executions");
        for (String segment : segments) {
            builder.pathSegment(segment);
        }
        return builder.build().toUriString();
    }

    private <T> ResponseEntity<T> exchange(
            HttpMethod method,
            String uri,
            HttpEntity<?> entity,
            Class<T> responseType
    ) {
        try {
            ResponseEntity<T> response = restTemplate.exchange(uri, method, entity, responseType);
            if (responseType != byte[].class && response.getBody() == null) {
                throw new RobotRunnerUnavailableException("Le Runner a retourne une reponse vide");
            }
            return response;
        } catch (HttpClientErrorException.BadRequest exception) {
            String code = runnerErrorCode(exception);
            log.warn("robot_runner_http_rejected method={} path={} status={} code={}", method,
                    UriComponentsBuilder.fromUriString(uri).build().getPath(),
                    exception.getStatusCode().value(), code);
            throw new InvalidRobotExecutionException(exception.getStatusCode().value(), code);
        } catch (HttpClientErrorException.NotFound exception) {
            throw new RobotExecutionNotFoundException();
        } catch (HttpClientErrorException | HttpServerErrorException exception) {
            throw new RobotRunnerUnavailableException("Le Runner a refuse la requete", exception);
        } catch (ResourceAccessException exception) {
            if (hasSocketTimeout(exception)) {
                throw new RobotRunnerTimeoutException(exception);
            }
            throw new RobotRunnerUnavailableException("Le Runner est indisponible", exception);
        } catch (RestClientException exception) {
            throw new RobotRunnerUnavailableException("Communication avec le Runner impossible", exception);
        }
    }

    private String runnerErrorCode(HttpClientErrorException exception) {
        String body = exception.getResponseBodyAsString();
        Matcher matcher = ERROR_CODE.matcher(body == null ? "" : body);
        return matcher.find() ? matcher.group(1) : "UNSPECIFIED";
    }

    /** Exact wire fields for diagnosis, except the request signature and header token. */
    private Map<String, Object> safePayload(VerifiedRobotExecutionRequest request) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("schemaVersion", request.schemaVersion());
        payload.put("authorizationId", request.authorizationId());
        payload.put("issuedAt", request.issuedAt());
        payload.put("expiresAt", request.expiresAt());
        payload.put("suiteReference", request.suiteReference());
        payload.put("suiteSha256", request.suiteSha256());
        payload.put("suiteBytes", request.suiteBytes());
        payload.put("resources", request.resources().stream().map(resource -> Map.of(
                "relativePath", resource.relativePath(), "sha256", resource.sha256())).toList());
        payload.put("imageDigest", request.imageDigest());
        payload.put("baseUrl", request.baseUrl());
        payload.put("signature", "<redacted>");
        return payload;
    }

    private boolean hasSocketTimeout(Throwable exception) {
        Throwable current = exception;
        while (current != null) {
            if (current instanceof SocketTimeoutException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
