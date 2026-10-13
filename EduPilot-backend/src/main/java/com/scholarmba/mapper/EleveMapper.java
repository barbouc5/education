package com.scholarmba.mapper;

import com.scholarmba.dto.EleveDTO;
import com.scholarmba.entity.Eleve;
import org.springframework.stereotype.Component;

@Component
public class EleveMapper {

    public EleveDTO toDto(Eleve entity) {
        if (entity == null) return null;

        EleveDTO dto = new EleveDTO();
        dto.setId(entity.getId());
        dto.setNumeroEleve(entity.getNumeroEleve());
        dto.setNom(entity.getNom());
        dto.setPrenom(entity.getPrenom());
        dto.setSexe(entity.getSexe());
        dto.setDateNaissance(entity.getDateNaissance());
        dto.setEmail(entity.getEmail());
        dto.setTelephone(entity.getTelephone());
        dto.setAdresse(entity.getAdresse());
        dto.setActif(entity.getActif());
        return dto;
    }

    public Eleve toEntity(EleveDTO dto) {
        if (dto == null) return null;

        Eleve entity = new Eleve();
        entity.setId(dto.getId());
        entity.setNumeroEleve(dto.getNumeroEleve());
        entity.setNom(dto.getNom());
        entity.setPrenom(dto.getPrenom());
        entity.setSexe(dto.getSexe());
        entity.setDateNaissance(dto.getDateNaissance());
        entity.setEmail(dto.getEmail());
        entity.setTelephone(dto.getTelephone());
        entity.setAdresse(dto.getAdresse());
        entity.setActif(dto.getActif());
        return entity;
    }
}
