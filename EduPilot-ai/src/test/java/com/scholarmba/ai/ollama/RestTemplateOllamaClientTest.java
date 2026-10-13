package com.scholarmba.ai.ollama;

import com.scholarmba.ai.robot.exception.MalformedOllamaResponseException;
import com.scholarmba.ai.robot.exception.OllamaUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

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
                .containsEntry("format", "json");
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
}
