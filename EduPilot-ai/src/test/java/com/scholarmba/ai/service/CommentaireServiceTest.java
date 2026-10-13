package com.scholarmba.ai.service;

import com.scholarmba.ai.ollama.OllamaClient;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CommentaireServiceTest {

    @Test
    void preservesExistingCommentGenerationBehavior() {
        OllamaClient client = mock(OllamaClient.class);
        when(client.generateText("prompt existant")).thenReturn("commentaire genere");

        assertThat(new CommentaireService(client).genererCommentaire("prompt existant"))
                .isEqualTo("commentaire genere");
        verify(client).generateText("prompt existant");
    }

    @Test
    void preservesExistingFallbackMessage() {
        OllamaClient client = mock(OllamaClient.class);

        assertThat(new CommentaireService(client).genererCommentaire("prompt"))
                .isEqualTo("Erreur lors de la génération par le modèle IA.");
    }
}
