package com.scholarmba.ai.ollama;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.exception.MalformedOllamaResponseException;
import com.scholarmba.ai.robot.exception.OllamaUnavailableException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RestTemplateOllamaClientTest {

    @Test
    void requestsJsonModeWithoutChangingTheConfiguredUrlOrModel() {
        RestTemplate restTemplate = mock(RestTemplate.class);
        RestTemplateOllamaClient client = new RestTemplateOllamaClient(
                restTemplate, "http://configured/api/generate", "configured-model"
        );
        when(restTemplate.postForEntity(
                eq("http://configured/api/generate"),
                org.mockito.ArgumentMatchers.<HttpEntity<Map<String, Object>>>any(),
                eq(Map.class)
        )).thenReturn(ResponseEntity.ok(Map.of("response", "{\"schemaVersion\":\"1.0\"}")));

        assertThat(client.generateJson("prompt controle")).isEqualTo("{\"schemaVersion\":\"1.0\"}");

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<HttpEntity<Map<String, Object>>> request =
                org.mockito.ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(
                eq("http://configured/api/generate"), request.capture(), eq(Map.class)
        );
        assertThat(request.getValue().getBody()).containsEntry("model", "configured-model")
                .containsEntry("prompt", "prompt controle")
                .containsEntry("stream", false)
                .containsEntry("format", "json")
                .doesNotContainKeys("num_predict", "num_ctx");
        assertThat(request.getValue().getBody().get("options"))
                .isEqualTo(Map.of("temperature", 0));
    }

    @Test
    void rejectsMissingTextResponseInJsonMode() {
        RestTemplate restTemplate = mock(RestTemplate.class);
        RestTemplateOllamaClient client = new RestTemplateOllamaClient(restTemplate, "url", "model");
        when(restTemplate.postForEntity(eq("url"), org.mockito.ArgumentMatchers.any(), eq(Map.class)))
                .thenReturn(ResponseEntity.ok(Map.of("done", true)));

        assertThatThrownBy(() -> client.generateJson("prompt"))
                .isInstanceOf(MalformedOllamaResponseException.class);
    }

    @Test
    void mapsTransportFailuresToOllamaUnavailable() {
        RestTemplate restTemplate = mock(RestTemplate.class);
        RestTemplateOllamaClient client = new RestTemplateOllamaClient(restTemplate, "url", "model");
        when(restTemplate.postForEntity(eq("url"), org.mockito.ArgumentMatchers.any(), eq(Map.class)))
                .thenThrow(new ResourceAccessException("connexion refusee"));

        assertThatThrownBy(() -> client.generateJson("prompt"))
                .isInstanceOf(OllamaUnavailableException.class)
                .hasCauseInstanceOf(ResourceAccessException.class);
    }

    @Test void categorizesReadTimeoutWithoutExposingTransportDetails() {
        RestTemplate restTemplate = mock(RestTemplate.class);
        RestTemplateOllamaClient client = new RestTemplateOllamaClient(restTemplate, "url-privee", "modele-prive");
        when(restTemplate.postForEntity(eq("url-privee"), org.mockito.ArgumentMatchers.any(), eq(Map.class)))
                .thenThrow(new ResourceAccessException("timeout sensible", new SocketTimeoutException()));

        assertThatThrownBy(() -> client.generateJson("prompt sensible"))
                .isInstanceOf(OllamaUnavailableException.class)
                .extracting(error -> ((OllamaUnavailableException) error).category())
                .isEqualTo(OllamaUnavailableException.Category.TIMEOUT);
    }

    @Test void categorizesConnectionAndHttpFailuresSeparately() {
        RestTemplate restTemplate = mock(RestTemplate.class);
        RestTemplateOllamaClient client = new RestTemplateOllamaClient(restTemplate, "url", "model");
        when(restTemplate.postForEntity(eq("url"), org.mockito.ArgumentMatchers.any(), eq(Map.class)))
                .thenThrow(new ResourceAccessException("refused", new ConnectException()));
        assertThatThrownBy(() -> client.generateJson("prompt"))
                .isInstanceOf(OllamaUnavailableException.class)
                .extracting(error -> ((OllamaUnavailableException) error).category())
                .isEqualTo(OllamaUnavailableException.Category.CONNECTION);

        when(restTemplate.postForEntity(eq("url"), org.mockito.ArgumentMatchers.any(), eq(Map.class)))
                .thenThrow(HttpServerErrorException.create(org.springframework.http.HttpStatus.BAD_GATEWAY, "bad gateway", null, null, null));
        assertThatThrownBy(() -> client.generateJson("prompt"))
                .isInstanceOf(OllamaUnavailableException.class)
                .extracting(error -> ((OllamaUnavailableException) error).category())
                .isEqualTo(OllamaUnavailableException.Category.HTTP);
    }

    @Test
    void capturesTheReplayBodyOnlyWhenExplicitlyEnabled() throws Exception {
        RestTemplate restTemplate = mock(RestTemplate.class);
        Path capture = Files.createTempFile("edupilot-ollama-request-", ".json");
        try {
            RestTemplateOllamaClient client = new RestTemplateOllamaClient(
                    restTemplate, "url", "gemma2:2b", capture.toString(), new ObjectMapper());
            when(restTemplate.postForEntity(eq("url"), org.mockito.ArgumentMatchers.any(), eq(Map.class)))
                    .thenReturn(ResponseEntity.ok(Map.of("response", "{}")));

            client.generateJson("demande-metier-confidentielle");

            @SuppressWarnings("unchecked")
            Map<String, Object> body = new ObjectMapper().readValue(Files.readAllBytes(capture), Map.class);
            assertThat(body).containsEntry("model", "gemma2:2b")
                    .containsEntry("stream", false)
                    .containsEntry("format", "json")
                    .doesNotContainKeys("num_predict", "num_ctx");
            assertThat(body.get("options")).isEqualTo(Map.of("temperature", 0));
            assertThat(body.get("prompt")).isEqualTo("demande-metier-confidentielle");
        } finally {
            Files.deleteIfExists(capture);
        }
    }

    @Test
    void ignoresDiagnosticCaptureFailureToPreserveGenerationBehavior() {
        RestTemplate restTemplate = mock(RestTemplate.class);
        try {
            Path directory = Files.createTempDirectory("edupilot-ollama-capture-directory-");
            try {
                RestTemplateOllamaClient client = new RestTemplateOllamaClient(
                        restTemplate, "url", "model", directory.toString(), new ObjectMapper());
                when(restTemplate.postForEntity(eq("url"), org.mockito.ArgumentMatchers.any(), eq(Map.class)))
                        .thenReturn(ResponseEntity.ok(Map.of("response", "{}")));
                assertThat(client.generateJson("prompt")).isEqualTo("{}");
            } finally {
                Files.deleteIfExists(directory);
            }
        } catch (java.io.IOException exception) {
            throw new AssertionError("Unable to prepare diagnostic capture test", exception);
        }
    }
}
