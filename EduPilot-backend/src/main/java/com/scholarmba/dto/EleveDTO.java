package com.scholarmba.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.time.LocalDate;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class EleveDTO {
    private Long id;
    private String numeroEleve;
    private String nom;
    private String prenom;
    private String sexe;
    private LocalDate dateNaissance;
    private String email;
    private String telephone;
    private String adresse;
    private Boolean actif;
    private Double moyenne;
    private Integer absences;
    private String classeLibelle;
    private String risque;
}
