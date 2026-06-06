
package com.scholarmba.service;

import com.scholarmba.entity.Scolarite;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

@Service
public class AICommentService {

    public String generate(Scolarite scolarite, BigDecimal moyenne) {
        if (scolarite == null || moyenne == null) {
            return "Commentaire indisponible";
        }

        double avg = moyenne.doubleValue();

        if (avg >= 18) {
            return "Excellent travail cette période. L'élève démontre une très bonne maîtrise des compétences.";
        }

        if (avg >= 16) {
            return "Très bon travail. L'élève poursuit sa progression avec régularité et rigueur.";
        }

        if (avg >= 14) {
            return "Bon travail général avec une progression encourageante.";
        }

        if (avg >= 12) {
            return "Travail satisfaisant. Quelques efforts supplémentaires permettraient d'améliorer les résultats.";
        }

        if (avg >= 10) {
            return "Travail acceptable mais des efforts supplémentaires sont nécessaires.";
        }

        return "Des efforts supplémentaires sont nécessaires afin de consolider les acquis.";
    }
}
