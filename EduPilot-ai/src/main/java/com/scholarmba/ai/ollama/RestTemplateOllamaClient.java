package com.scholarmba.ai.ollama;

import com.scholarmba.ai.robot.exception.MalformedOllamaResponseException;
import com.scholarmba.ai.robot.exception.OllamaUnavailableException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class RestTemplateOllamaClient implements OllamaClient {

    private final RestTemplate restTemplate;
    private final String ollamaApiUrl;
    private final String ollamaModel;

    public RestTemplateOllamaClient(
            RestTemplate restTemplate,
            @Value("${ollama.api-url}") String ollamaApiUrl,
            @Value("${ollama.model}") String ollamaModel
    ) {
        this.restTemplate = restTemplate;
        this.ollamaApiUrl = ollamaApiUrl;
        this.ollamaModel = ollamaModel;
    }

    @Override
    public String generateText(String prompt) {
        Map<String, Object> body = baseRequest(prompt);
        return post(body, false);
    }

    @Override
    public String generateJson(String prompt) {
        Map<String, Object> body = baseRequest(prompt);
        body.put("format", "json");
        body.put("options", Map.of("temperature", 0));
        return post(body, true);
    }

    private Map<String, Object> baseRequest(String prompt) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", ollamaModel);
        body.put("prompt", prompt);
        body.put("stream", false);
        return body;
    }

    private String post(Map<String, Object> body, boolean requireTextResponse) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);

        try {
            ResponseEntity<Map> response = restTemplate.postForEntity(ollamaApiUrl, request, Map.class);
            Object generatedText = response.getBody() == null ? null : response.getBody().get("response");
            if (generatedText instanceof String text) {
                return text;
            }
            if (!requireTextResponse && generatedText != null) {
                return generatedText.toString();
            }
            if (requireTextResponse) {
                throw new MalformedOllamaResponseException(
                        "La reponse Ollama ne contient pas de champ response textuel"
                );
            }
            return null;
        } catch (RestClientException exception) {
            throw new OllamaUnavailableException("Ollama est indisponible", exception);
        }
    }
}
