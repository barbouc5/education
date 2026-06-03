package com.scholarmba.controller;

import com.scholarmba.service.OllamaService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/ia")
@CrossOrigin(origins = "http://localhost:4200")
public class IaController {

    @Autowired
    private OllamaService ollamaService;

    @PostMapping("/commentaire")
    public Map<String, String> generer(
            @RequestBody Map<String, String> body
    ) {

        String prompt = body.get("prompt");

        String response =
                ollamaService.generateCommentaire(prompt);

        return Map.of(
                "response",
                response
        );
    }
}