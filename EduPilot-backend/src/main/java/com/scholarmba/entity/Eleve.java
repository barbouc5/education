package com.scholarmba.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.time.LocalDate;

@Entity
@Table(name = "eleve")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Eleve {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "numero_eleve", unique = true, nullable = false)
    private String numeroEleve;

    @Column(nullable = false)
    private String nom;

    @Column(nullable = false)
    private String prenom;

    private String sexe;

    @Column(name = "date_naissance")
    private LocalDate dateNaissance;

    private String email;
    private String telephone;
    private String adresse;

    private Boolean actif;
}
