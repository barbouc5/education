package com.scholarmba.ai.client;

import org.springframework.stereotype.Component;

@Component
public class OpenAIClientMockImpl implements OpenAIClient {

    @Override
    public String generateText(String prompt) {
        // This is a mock implementation.
        // In a real scenario, this would call the OpenAI API.
        return "Ceci est un commentaire généré par l'IA pour le prompt: \"" + prompt + "\"";
    }
}
