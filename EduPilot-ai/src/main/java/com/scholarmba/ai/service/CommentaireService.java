package com.scholarmba.ai.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

@Service
public class CommentaireService {

    private final RestTemplate restTemplate;
    private final String ollamaApiUrl;
    private final String ollamaModel;

    public CommentaireService(
            RestTemplate restTemplate,
            @Value("${ollama.api-url}") String ollamaApiUrl,
            @Value("${ollama.model}") String ollamaModel
    ) {
        this.restTemplate = restTemplate;
        this.ollamaApiUrl = ollamaApiUrl;
        this.ollamaModel = ollamaModel;
    }

    public String genererCommentaire(String prompt) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> body = Map.of(
                "model", ollamaModel,
                "prompt", prompt,
                "stream", false
        );

        HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);
        ResponseEntity<Map> response =
                restTemplate.postForEntity(ollamaApiUrl, request, Map.class);

        if (response.getBody() != null && response.getBody().containsKey("response")) {
            return response.getBody().get("response").toString();
        }
        return "Erreur lors de la génération par le modèle IA.";
    }
}