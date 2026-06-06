package com.scholarmba.controller;

import com.scholarmba.dto.EleveDto;
import com.scholarmba.mapper.EleveMapper;
import com.scholarmba.service.EleveService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/eleves")
@CrossOrigin("*")
public class EleveController {

    private final EleveService eleveService;
    private final EleveMapper eleveMapper;

    public EleveController(EleveService eleveService, EleveMapper eleveMapper) {
        this.eleveService = eleveService;
        this.eleveMapper = eleveMapper;
    }

    @GetMapping
    public List<EleveDto> findAll() {
        return eleveService.findAll().stream().map(eleveMapper::toDto).toList();
    }

    @GetMapping("/actifs")
    public List<EleveDto> findActifs() {
        return eleveService.findActifs().stream().map(eleveMapper::toDto).toList();
    }

    @GetMapping("/{id}")
    public EleveDto findById(@PathVariable Long id) {
        return eleveService.findById(id)
                .map(eleveMapper::toDto)
                .orElseThrow(() -> new IllegalArgumentException("Eleve non trouve: " + id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public EleveDto create(@RequestBody EleveDto dto) {
        return eleveMapper.toDto(eleveService.save(eleveMapper.toEntity(dto)));
    }

    @PutMapping("/{id}")
    public EleveDto update(@PathVariable Long id, @RequestBody EleveDto dto) {
        return eleveService.findById(id)
                .map(existing -> {
                    dto.setId(id);
                    return eleveMapper.toDto(eleveService.save(eleveMapper.toEntity(dto)));
                })
                .orElseThrow(() -> new IllegalArgumentException("Eleve non trouve: " + id));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        eleveService.deleteById(id);
    }
}
