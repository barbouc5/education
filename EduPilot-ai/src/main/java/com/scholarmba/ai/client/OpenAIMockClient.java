package com.scholarmba.ai.client;

import org.springframework.stereotype.Component;

@Component
public class OpenAIMockClient implements OpenAIClient {
    @Override
    public String generateText(String prompt) {
        // Implémentation mock
        if (prompt.contains("excellent")) {
            return "L'IA a détecté un excellent potentiel. Continuez ainsi !";
        } else if (prompt.contains("moyen")) {
            return "L'IA suggère des pistes d'amélioration. Un suivi personnalisé pourrait être bénéfique.";
        } else {
            return "Commentaire généré par l'IA (mock) : " + prompt;
        }
    }
}
