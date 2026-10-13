package com.scholarmba.ai.ollama;

public interface OllamaClient {

    String generateText(String prompt);

    String generateJson(String prompt);
}
