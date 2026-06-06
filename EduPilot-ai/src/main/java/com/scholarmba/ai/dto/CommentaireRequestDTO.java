package com.scholarmba.ai.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.DecimalMin;
import lombok.Data;

@Data
public class CommentaireRequestDTO {
    @NotBlank(message = "Le nom de l'élève est obligatoire")
    private String nomEleve;

    @NotNull(message = "La moyenne est obligatoire")
    @DecimalMin(value = "0.0", message = "La moyenne doit être supérieure ou égale à 0.0")
    private Double moyenne;

    @NotBlank(message = "La matière est obligatoire")
    private String matiere;
}
