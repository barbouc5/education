package com.scholarmba.dto;

import lombok.Data;

@Data
public class BulletinMatiereDTO {
    private Long id;
    private String coursNom;
    private Double moyenne;
    private String commentaire;
}
