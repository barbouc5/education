package com.scholarmba.ai.controller;

import com.scholarmba.ai.dto.CommentaireRequestDTO;
import com.scholarmba.ai.dto.CommentaireResponseDTO;
import com.scholarmba.ai.service.CommentaireService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/commentaires")
@RequiredArgsConstructor
@Tag(name = "Commentaires IA", description = "API pour la génération de commentaires pédagogiques par IA")
public class CommentaireController {

    private final CommentaireService commentaireService;

    @Operation(summary = "Générer un commentaire pédagogique",
               description = "Génère un commentaire basé sur le nom de l'élève, sa moyenne et la matière.",
               responses = {
                   @ApiResponse(responseCode = "200", description = "Commentaire généré avec succès"),
                   @ApiResponse(responseCode = "400", description = "Requête invalide")
               })
    @PostMapping
    public ResponseEntity<CommentaireResponseDTO> genererCommentaire(@Valid @RequestBody CommentaireRequestDTO request) {
        CommentaireResponseDTO response = commentaireService.genererCommentaire(request);
        return ResponseEntity.ok(response);
    }
}
