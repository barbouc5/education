
package com.scholarmba.service;

import com.scholarmba.model.*;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class ReportCardService {

    public ReportCard build(Long studentId) {

        return new ReportCard(
            "Sophie Martin",
            "3A",
            18.5,
            List.of(
                new Grade("Math", 19.0),
                new Grade("French", 18.0),
                new Grade("English", 17.5)
            ),
            "Excellent travail cette période."
        );
    }
}
