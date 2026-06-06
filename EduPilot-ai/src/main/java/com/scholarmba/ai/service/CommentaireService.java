package com.scholarmba.ai.service;

import com.scholarmba.ai.dto.CommentaireRequestDTO;
import com.scholarmba.ai.dto.CommentaireResponseDTO;
import org.springframework.stereotype.Service;

@Service
public class CommentaireService {

    public CommentaireResponseDTO genererCommentaire(CommentaireRequestDTO request) {
        // Implémentation mock pour l'instant
        String commentaire;
        if (request.getMoyenne() >= 15.0) {
            commentaire = "Excellent travail de " + request.getNomEleve() + " en " + request.getMatiere() + ". Très bons résultats.";
        } else if (request.getMoyenne() >= 12.0) {
            commentaire = "Bon travail de " + request.getNomEleve() + " en " + request.getMatiere() + ". Des efforts constants.";
        } else {
            commentaire = "Des efforts supplémentaires sont nécessaires pour " + request.getNomEleve() + " en " + request.getMatiere() + ".";
        }
        return CommentaireResponseDTO.builder().commentaire(commentaire).build();
    }
}
