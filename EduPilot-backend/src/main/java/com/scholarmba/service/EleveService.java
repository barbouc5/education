package com.scholarmba.service;

import com.scholarmba.dto.EleveDTO;
import com.scholarmba.repository.EleveRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class EleveService {

    private final EleveRepository eleveRepository;

    public List<EleveDTO> getAllEleves() {
        List<Map<String, Object>> rawData = eleveRepository.findAllWithStats();

        return rawData.stream().map(row -> {
            EleveDTO dto = new EleveDTO();
            dto.setId(((Number) row.get("id")).longValue());
            dto.setNom((String) row.get("nom"));
            dto.setPrenom((String) row.get("prenom"));
            dto.setNumeroEleve((String) row.get("numeroeleve"));

            Double moyenne = row.get("moyenne") != null ? ((Number) row.get("moyenne")).doubleValue() : 0.0;
            dto.setMoyenne(Math.round(moyenne * 100.0) / 100.0); // Arrondi à 2 décimales

            Integer absences = row.get("absences") != null ? ((Number) row.get("absences")).intValue() : 0;
            dto.setAbsences(absences);

            dto.setActif(true);
            return dto;
        }).collect(Collectors.toList());
    }

    public EleveDTO getEleveById(Long id) {
        // Pour simplifier, on filtre la liste globale
        return getAllEleves().stream()
                .filter(e -> e.getId().equals(id))
                .findFirst()
                .orElseThrow(() -> new RuntimeException("Eleve not found"));
    }
}
