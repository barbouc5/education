package com.scholarmba.ai.project.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ProjectRequest(
        @NotBlank(message = "L'identifiant technique est obligatoire")
        @Pattern(regexp = "[a-z][a-z0-9-]{1,49}",
                message = "L'identifiant technique doit contenir 2 à 50 lettres minuscules, chiffres ou tirets")
        String technicalKey,
        @NotBlank(message = "Le nom est obligatoire")
        @Size(max = 120, message = "Le nom ne doit pas dépasser 120 caractères") String name,
        @Size(max = 1000, message = "La description ne doit pas dépasser 1000 caractères") String description,
        @NotBlank(message = "Le type d'application est obligatoire")
        @Pattern(regexp = "[A-Z][A-Z0-9_]{1,39}",
                message = "Le type d'application doit contenir 2 à 40 lettres majuscules, chiffres ou underscores")
        String applicationType,
        boolean active,
        Long configurationVersion
) {
    public ProjectRequest {
        technicalKey = trim(technicalKey);
        name = trim(name);
        description = trim(description);
        applicationType = trim(applicationType);
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }
}
