
package com.scholarmba.controller;

import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import com.scholarmba.model.Student;
import com.scholarmba.service.StudentService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@CrossOrigin(origins = "http://localhost:4200")
public class EleveController {

    private final StudentService service;

    public EleveController(StudentService service) {
        this.service = service;
    }

    @GetMapping
    public List<Student> findAll() {
        return service.findAll();
    }

    @GetMapping("/api/eleves")
    public List<Map<String, Object>> getEleves() {

        return List.of(

                Map.of(
                        "id", 1,
                        "nom", "Adam",
                        "moyenne", 15.2
                ),

                Map.of(
                        "id", 2,
                        "nom", "Nour",
                        "moyenne", 17.4
                ),

                Map.of(
                        "id", 3,
                        "nom", "Fifi",
                        "moyenne", 2.0
                )

        );
    }
}