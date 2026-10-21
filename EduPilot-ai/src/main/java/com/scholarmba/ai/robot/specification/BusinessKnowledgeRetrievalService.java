package com.scholarmba.ai.robot.specification;

import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Local hybrid retrieval over the certified catalog only; no persistent index or generated scenarios. */
@Service
public class BusinessKnowledgeRetrievalService {
    private final ProjectRobotCatalogService catalogs;
    private final int characterBudget;

    public BusinessKnowledgeRetrievalService(ProjectRobotCatalogService catalogs,
                                             @Value("${edupilot.business-rag.context-character-budget:1800}") int characterBudget) {
        this.catalogs = catalogs;
        this.characterBudget = Math.max(200, characterBudget);
    }

    public List<BusinessKnowledge> retrieve(UUID projectId, long catalogVersion, String request, int limit) {
        ProjectRobotCatalogSnapshot catalog = catalogs.loadRequiredForGeneration(projectId);
        if (catalog == null || !catalog.projectId().equals(projectId) || catalog.configurationVersion() != catalogVersion) return List.of();
        return retrieve(catalog, request, limit);
    }

    /** Package-visible to make project/version isolation and ranking testable without a database. */
    List<BusinessKnowledge> retrieve(ProjectRobotCatalogSnapshot catalog, String request, int limit) {
        if (catalog == null || request == null || request.isBlank() || limit <= 0) return List.of();
        Set<String> requestTokens = tokens(request);
        List<BusinessKnowledge> candidates = new ArrayList<>();
        catalog.keywords().forEach(keyword -> {
            String keywordText = keyword.name();
            int score = score(requestTokens, keywordText);
            if (score > 0) candidates.add(knowledge(catalog, "CERTIFIED_KEYWORD", "keyword:" + keyword.normalizedName(),
                    "Capacité certifiée : " + keywordText + ".", score));
            keyword.arguments().forEach(argument -> argument.allowedValues().forEach(route -> {
                int routeScore = score(requestTokens, route + " " + routeBusinessTerms(route));
                if (routeScore > 0) candidates.add(knowledge(catalog, "CERTIFIED_ROUTE", "route:" + route,
                        "Route certifiée disponible pour " + routeBusinessTerms(route) + ".", routeScore));
            }));
        });
        List<BusinessKnowledge> result = new ArrayList<>();
        for (BusinessKnowledge item : candidates.stream().sorted(Comparator.comparingInt(BusinessKnowledge::relevanceScore).reversed()
                .thenComparing(BusinessKnowledge::id)).toList()) {
            if (result.size() >= limit || used(result) + item.content().length() > characterBudget) continue;
            result.add(item);
        }
        return List.copyOf(result);
    }

    private static int used(List<BusinessKnowledge> values) { return values.stream().mapToInt(value -> value.content().length()).sum(); }
    private static BusinessKnowledge knowledge(ProjectRobotCatalogSnapshot catalog, String type, String source, String content, int score) {
        return new BusinessKnowledge("catalog:" + catalog.configurationVersion() + ":" + source, type,
                catalog.projectId().toString(), catalog.configurationVersion(), content, "CERTIFIED_CATALOG", score, "HIGH");
    }
    private static int score(Set<String> requestTokens, String candidate) {
        Set<String> terms = tokens(candidate); int overlap = (int) terms.stream().filter(requestTokens::contains).count();
        return overlap == 0 ? 0 : overlap * 10 + (requestTokens.containsAll(terms) ? 5 : 0);
    }
    private static String routeBusinessTerms(String route) {
        return switch (route) { case "/eleves" -> "eleve eleves"; case "/cours" -> "cours"; case "/dashboard" -> "dashboard tableau bord"; default -> route.substring(1); };
    }
    private static Set<String> tokens(String value) {
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        LinkedHashSet<String> values = new LinkedHashSet<>();
        for (String token : normalized.split("[^a-z0-9]+")) if (token.length() > 2) values.add(token);
        return values;
    }
}
