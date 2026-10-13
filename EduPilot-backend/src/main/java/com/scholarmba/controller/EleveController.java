package com.scholarmba.controller;

import com.scholarmba.dto.EleveDTO;
import com.scholarmba.service.EleveService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/eleves")
@RequiredArgsConstructor
@CrossOrigin(origins = "http://localhost:4200")
public class EleveController {

    private final EleveService eleveService;

    @GetMapping
    public ResponseEntity<List<EleveDTO>> getAllEleves() {
        return ResponseEntity.ok(eleveService.getAllEleves());
    }

    @GetMapping("/{id}")
    public ResponseEntity<EleveDTO> getEleveById(@PathVariable Long id) {
        return ResponseEntity.ok(eleveService.getEleveById(id));
    }
}
