package com.scholarmba.ai.robot.catalog;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@Service
public class RobotKeywordCatalogService {

    static final String CATALOG_RESOURCE = "robot-keywords-v1.json";

    private final ObjectMapper objectMapper;
    private RobotKeywordCatalog catalog;
    private Map<String, RobotKeywordDefinition> definitionsByName = Map.of();

    public RobotKeywordCatalogService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper.copy()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    @PostConstruct
    public void initialize() {
        ClassPathResource resource = new ClassPathResource(CATALOG_RESOURCE);
        try (InputStream inputStream = resource.getInputStream()) {
            load(inputStream);
        } catch (IOException exception) {
            throw new IllegalStateException("Impossible de charger le catalogue Robot", exception);
        }
    }

    void load(InputStream inputStream) throws IOException {
        RobotKeywordCatalog loadedCatalog = objectMapper.readValue(inputStream, RobotKeywordCatalog.class);
        validateCatalog(loadedCatalog);

        Map<String, RobotKeywordDefinition> definitions = new LinkedHashMap<>();
        for (RobotKeywordDefinition definition : loadedCatalog.keywords()) {
            if (definitions.putIfAbsent(definition.name(), definition) != null) {
                throw new IllegalStateException("Mot-cle Robot duplique : " + definition.name());
            }
        }

        this.catalog = loadedCatalog;
        this.definitionsByName = Map.copyOf(definitions);
    }

    public RobotKeywordCatalog getCatalog() {
        ensureInitialized();
        return catalog;
    }

    public Optional<RobotKeywordDefinition> findByName(String name) {
        ensureInitialized();
        return Optional.ofNullable(definitionsByName.get(name));
    }

    private void validateCatalog(RobotKeywordCatalog loadedCatalog) {
        if (loadedCatalog == null || !"1.0".equals(loadedCatalog.version())) {
            throw new IllegalStateException("Version de catalogue Robot invalide");
        }
        if (loadedCatalog.keywords().isEmpty()) {
            throw new IllegalStateException("Le catalogue Robot est vide");
        }
        for (RobotKeywordDefinition keyword : loadedCatalog.keywords()) {
            if (keyword.name() == null || keyword.name().isBlank()) {
                throw new IllegalStateException("Nom de mot-cle Robot manquant");
            }
            for (RobotArgumentDefinition argument : keyword.arguments()) {
                if (argument.name() == null || argument.name().isBlank()
                        || argument.type() == null || argument.type().isBlank()
                        || argument.maxLength() < 1) {
                    throw new IllegalStateException("Definition d'argument Robot invalide");
                }
            }
        }
    }

    private void ensureInitialized() {
        if (catalog == null) {
            throw new IllegalStateException("Le catalogue Robot n'est pas initialise");
        }
    }
}
