package com.scholarmba.ai.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Slf4j
public class BusinessCatalogService {

    private final ResourceLoader resourceLoader;
    private final ObjectMapper objectMapper;

    @Getter
    private BusinessCatalog catalog;

    @PostConstruct
    public void init() {
        try {
            Resource resource = resourceLoader.getResource("classpath:catalog.json");
            this.catalog = objectMapper.readValue(resource.getInputStream(), BusinessCatalog.class);
            log.info("Business Catalog chargé avec succès ({} entités)", catalog.getEntities().size());
        } catch (IOException e) {
            log.error("Erreur lors du chargement du catalogue métier : {}", e.getMessage());
            this.catalog = new BusinessCatalog();
        }
    }

    public Optional<BusinessEntity> getEntity(String name) {
        return catalog.getEntities().stream()
                .filter(e -> e.getName().equalsIgnoreCase(name))
                .findFirst();
    }
}
