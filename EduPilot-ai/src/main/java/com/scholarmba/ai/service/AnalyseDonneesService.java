package com.scholarmba.ai.service;

import com.scholarmba.ai.catalog.BusinessCatalogService;
import com.scholarmba.ai.catalog.BusinessToSqlTranslator;
import com.scholarmba.ai.catalog.PromptCatalogBuilder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
@Slf4j
public class AnalyseDonneesService {

    private final CommentaireService ollamaService;
    private final BusinessCatalogService catalogService;
    private final PromptCatalogBuilder promptBuilder;
    private final BusinessToSqlTranslator translator;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    private static final Pattern FORBIDDEN_WORDS_PATTERN = Pattern.compile(
            "(?i).*\\b(supprimer|modifier|ajouter|créer|effacer|delete|update|insert|drop|truncate|alter|create)\\b.*"
    );

    private String buildSystemPrompt() {
        String businessContext = promptBuilder.buildContext(catalogService.getCatalog());
        return "# RÔLE\n" +
                "Tu es l'Analyste Métier d'EDU PILOTE. Tu convertis les questions en JSON métier.\n\n" +
                businessContext + "\n" +
                "# MISSION\n" +
                "Générer UNIQUEMENT un objet JSON respectant cette structure exacte :\n" +
                "{\n" +
                "  \"entity\": \"NOM_ENTITE\",\n" +
                "  \"fields\": [\"attr1\", \"attr2\"],\n" +
                "  \"filters\": [\n" +
                "    { \"field\": \"nom_attribut\", \"operator\": \"=\", \"value\": \"valeur\" }\n" +
                "  ]\n" +
                "}\n\n" +
                "# RÈGLES\n" +
                "1. NE GÉNÈRE JAMAIS DE SQL (Pas de SELECT, JOIN, WHERE).\n" +
                "2. Utilise uniquement les noms du catalogue métier.\n" +
                "3. Ne retourne que le JSON, pas d'explication.\n";
    }

    public String analyser(String questionUtilisateur) {
        if (FORBIDDEN_WORDS_PATTERN.matcher(questionUtilisateur).matches()) {
            return "Opération impossible : je ne suis pas autorisé à modifier les données.";
        }

        try {
            // 1. LLM : Texte -> JSON Métier
            String businessJson = ollamaService.genererCommentaire(buildSystemPrompt() + "\nQUESTION : " + questionUtilisateur).trim();
            businessJson = cleanJsonResponse(businessJson);
            log.info("JSON Métier reçu : {}", businessJson);

            // 2. Traduction et Exécution
            String sql = translator.translate(businessJson);
            log.info("SQL traduit : {}", sql);

            List<Map<String, Object>> resultats = jdbcTemplate.queryForList(sql);

            // 3. Restitution directe des données, sans nouvelle génération par le LLM
            return formaterResultats(resultats);

        } catch (Exception e) {
            log.error("Erreur d'analyse", e);
            return "Désolé, je n'ai pas pu analyser votre demande. Essayez d'être plus précis.";
        }
    }

    private String formaterResultats(List<Map<String, Object>> resultats) {
        if (resultats.isEmpty()) {
            return "Aucun résultat.";
        }

        List<String> entetes = List.copyOf(resultats.get(0).keySet());
        StringBuilder affichage = new StringBuilder(String.join(" | ", entetes));

        for (Map<String, Object> ligne : resultats) {
            affichage.append('\n');
            for (int i = 0; i < entetes.size(); i++) {
                if (i > 0) {
                    affichage.append(" | ");
                }
                Object valeur = ligne.get(entetes.get(i));
                if (valeur != null) {
                    affichage.append(valeur.toString().replace('\r', ' ').replace('\n', ' '));
                }
            }
        }
        return affichage.toString();
    }

    private String cleanJsonResponse(String raw) throws Exception {
        String cleaned = raw.replaceAll("(?i)```json", "").replaceAll("```", "").trim();
        // Si c'est un tableau [ {...} ], on prend le premier élément
        JsonNode node = objectMapper.readTree(cleaned);
        if (node.isArray() && node.size() > 0) {
            return node.get(0).toString();
        }
        return cleaned;
    }
}
