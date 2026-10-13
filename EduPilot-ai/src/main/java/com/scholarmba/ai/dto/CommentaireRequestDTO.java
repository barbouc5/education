package com.scholarmba.ai.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import lombok.Data;

@Data
public class CommentaireRequestDTO {
    @NotBlank(message = "Le nom de l'élève est obligatoire")
    private String nomEleve;

    @NotNull(message = "La moyenne est obligatoire")
    @DecimalMin(value = "0.0")
    private Double moyenne;

    @NotBlank(message = "La matière est obligatoire")
    private String matiere;

    @NotNull(message = "Le nombre d'absences est obligatoire")
    @Min(0)
    private Integer nbAbsences;
}
