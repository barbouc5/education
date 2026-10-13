package com.scholarmba.ai.controller;

import com.scholarmba.ai.dto.CommentaireRequestDTO;
import com.scholarmba.ai.dto.CommentaireResponseDTO;
import com.scholarmba.ai.dto.PromptRequestDTO;
import com.scholarmba.ai.service.AnalyseDonneesService;
import com.scholarmba.ai.service.CommentaireService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/commentaires")
@RequiredArgsConstructor
@CrossOrigin(origins = {
        "http://localhost:4200",
        "http://localhost:14200",
        "http://localhost:65504"
})
public class CommentaireController {

    private final CommentaireService commentaireService;
    private final AnalyseDonneesService analyseDonneesService;

    @PostMapping
    public ResponseEntity<CommentaireResponseDTO> genererCommentaire(@Valid @RequestBody CommentaireRequestDTO requestDTO) {
        String evaluationMoyenne = requestDTO.getMoyenne() >= 13.0 ? "de bons résultats" : "des résultats à améliorer";
        String evaluationAbsences = requestDTO.getNbAbsences() == 0 ? "une excellente assiduité" : "quelques absences";

        String prompt = String.format(
            "Rédige un commentaire pédagogique (2-3 phrases) pour l'élève %s. Profil : Moyenne %.2f/20 (%s) et %s. Soyez constructif.",
            requestDTO.getNomEleve(), requestDTO.getMoyenne(), evaluationMoyenne, evaluationAbsences
        );

        String commentaire = commentaireService.genererCommentaire(prompt);
        return ResponseEntity.ok(CommentaireResponseDTO.builder().commentaire(commentaire).build());
    }

    @PostMapping("/libre")
    public ResponseEntity<CommentaireResponseDTO> genererLibre(@Valid @RequestBody PromptRequestDTO requestDTO) {
        // On utilise maintenant le service d'analyse de données (SQL + Analyse)
        String analyse = analyseDonneesService.analyser(requestDTO.getPrompt());
        return ResponseEntity.ok(CommentaireResponseDTO.builder().commentaire(analyse).build());
    }
}
