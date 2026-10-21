package com.scholarmba.ai.robot.execution.client;

import com.scholarmba.ai.robot.execution.config.RobotRunnerProperties;
import com.scholarmba.ai.robot.execution.dto.RobotExecutionResponse;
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

import java.net.SocketTimeoutException;
import java.util.Map;
import java.util.UUID;

@Component
public class RestTemplateRobotRunnerClient implements RobotRunnerClient {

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
        String token = properties.getRunnerToken();
        if (token == null || token.isBlank()) {
            throw new RobotRunnerUnavailableException("Le jeton du Runner n est pas configure");
        }
        HttpHeaders headers = new HttpHeaders();
        headers.set(TOKEN_HEADER, token);
        headers.setAccept(java.util.List.of(MediaType.APPLICATION_JSON, MediaType.ALL));
        return headers;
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
            throw new InvalidRobotExecutionException();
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
