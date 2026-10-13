package com.scholarmba.repository;

import com.scholarmba.entity.Eleve;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

@Repository
public interface EleveRepository extends JpaRepository<Eleve, Long> {

    @Query(value = "SELECT e.id, e.nom, e.prenom, e.numero_eleve as numeroEleve, " +
           "AVG(n.valeur) as moyenne, COUNT(DISTINCT a.id) as absences " +
           "FROM eleve e " +
           "LEFT JOIN scolarite s ON e.id = s.eleve_id " +
           "LEFT JOIN note n ON s.id = n.scolarite_id " +
           "LEFT JOIN absence a ON s.id = a.scolarite_id " +
           "GROUP BY e.id, e.nom, e.prenom, e.numero_eleve", nativeQuery = true)
    List<Map<String, Object>> findAllWithStats();
}
