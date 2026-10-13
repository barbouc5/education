package com.scholarmba.dto;

import lombok.Data;

@Data
public class EnseignantDTO {
    private Long id;
    private String matricule;
    private String nom;
    private String prenom;
    private String email;
}
