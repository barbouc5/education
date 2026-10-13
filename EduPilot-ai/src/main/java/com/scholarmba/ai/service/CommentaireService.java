package com.scholarmba.ai.service;

import com.scholarmba.ai.ollama.OllamaClient;
import org.springframework.stereotype.Service;

@Service
public class CommentaireService {

    private final OllamaClient ollamaClient;

    public CommentaireService(OllamaClient ollamaClient) {
        this.ollamaClient = ollamaClient;
    }

    public String genererCommentaire(String prompt) {
        String response = ollamaClient.generateText(prompt);
        return response != null ? response : "Erreur lors de la génération par le modèle IA.";
    }
}
