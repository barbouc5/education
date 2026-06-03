
package com.scholarmba.service;

import com.scholarmba.model.Student;
import org.springframework.stereotype.Service;

@Service
public class AICommentService {

    public String generate(Student student) {

        if(student.getAverage() >= 16) {
            return "Excellent travail cette période. L'élève démontre une très bonne maîtrise des compétences.";
        }

        if(student.getAverage() >= 10) {
            return "Bon travail général avec une progression encourageante.";
        }

        return "Des efforts supplémentaires sont nécessaires afin de consolider les acquis.";
    }
}
