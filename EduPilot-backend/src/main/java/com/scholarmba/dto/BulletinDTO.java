package com.scholarmba.dto;

import lombok.Data;
import java.util.List;

@Data
public class BulletinDTO {
    private Long id;
    private String eleveNomComplet;
    private String classeLibelle;
    private String periodeLibelle;
    private Double moyenneGenerale;
    private String commentaireGeneral;
    private List<BulletinMatiereDTO> matieres;
}
