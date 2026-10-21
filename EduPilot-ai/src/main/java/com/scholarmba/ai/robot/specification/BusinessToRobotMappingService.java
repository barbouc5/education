package com.scholarmba.ai.robot.specification;

import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeyword;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Deterministic, versioned semantic rules; never accepts a keyword outside the certified catalog. */
@Component
public class BusinessToRobotMappingService {
    public static final String RULESET_VERSION = "6.1.3";
    private static final String NAVIGATION = "SEMANTIC_NAVIGATION_V1";
    private static final String PAGE_TITLE = "SEMANTIC_PAGE_TITLE_V1";
    private static final String SHELL = "SEMANTIC_SHELL_V1";
    // "consulter" and "afficher" are intentionally excluded: without a page marker they can mean reading data,
    // which must not be silently downgraded to navigation.
    private static final Set<String> NAVIGATION_VERBS = Set.of("ouvrir", "aller", "naviguer", "acceder");
    private static final Set<String> VERIFY_VERBS = Set.of("verifier", "controler", "valider", "confirmer");
    private static final Map<String, String> ROUTES = Map.ofEntries(
            Map.entry("dashboard", "/dashboard"), Map.entry("tableau de bord", "/dashboard"),
            Map.entry("eleve", "/eleves"), Map.entry("eleves", "/eleves"),
            Map.entry("classe", "/classes"), Map.entry("classes", "/classes"),
            Map.entry("enseignant", "/enseignants"), Map.entry("enseignants", "/enseignants"),
            Map.entry("cours", "/cours"), Map.entry("note", "/notes"), Map.entry("notes", "/notes"),
            Map.entry("absence", "/absences"), Map.entry("absences", "/absences"),
            Map.entry("bulletin", "/bulletins"), Map.entry("bulletins", "/bulletins"),
            Map.entry("administration", "/administration"));

    public record ResolvedStep(int index, String keywordName, List<String> data, String ruleId) {
        public ResolvedStep { data = data == null ? List.of() : List.copyOf(data); }
    }
    public record MappingResult(String status, List<String> mappings, List<String> blockers,
                                List<String> blockerCodes, List<String> ruleIds,
                                List<ResolvedStep> resolvedSteps, long catalogVersion) {
        public MappingResult {
            mappings = mappings == null ? List.of() : List.copyOf(mappings);
            blockers = blockers == null ? List.of() : List.copyOf(blockers);
            blockerCodes = blockerCodes == null ? List.of() : List.copyOf(blockerCodes);
            ruleIds = ruleIds == null ? List.of() : List.copyOf(ruleIds);
            resolvedSteps = resolvedSteps == null ? List.of() : List.copyOf(resolvedSteps);
        }
    }

    public MappingResult map(BusinessTestUnderstanding understanding, ProjectRobotCatalogSnapshot catalog) {
        if (understanding == null || catalog == null) return new MappingResult("BLOCKED", List.of(), List.of("Compréhension ou catalogue absent"), List.of("MAPPING_INPUT_MISSING"), List.of(), List.of(), 0);
        List<String> mappings = new ArrayList<>(), blockers = new ArrayList<>(), codes = new ArrayList<>(), ruleIds = new ArrayList<>();
        List<ResolvedStep> resolved = new ArrayList<>();
        for (int index = 0; index < understanding.steps().size(); index++) {
            var step = understanding.steps().get(index);
            List<Proposal> certified = proposals(step).stream().filter(p -> keyword(catalog, p.keywordName()) != null).toList();
            if (certified.size() != 1) {
                String code = certified.isEmpty() ? "CAPABILITY_NOT_CERTIFIED" : "MAPPING_AMBIGUOUS";
                codes.add(code); blockers.add("steps[" + index + "]: " + (certified.isEmpty() ? "capacité Robot certifiée absente" : "correspondance Robot ambiguë"));
                continue;
            }
            Proposal proposal = certified.getFirst(); ProjectRobotKeyword keyword = keyword(catalog, proposal.keywordName());
            String problem = validateArguments(keyword, proposal.data());
            if (problem != null) { codes.add("MAPPING_ARGUMENT_INVALID"); blockers.add("steps[" + index + "]: " + problem); continue; }
            mappings.add("steps[" + index + "] -> " + keyword.name()); ruleIds.add(proposal.ruleId());
            resolved.add(new ResolvedStep(index, keyword.name(), proposal.data(), proposal.ruleId()));
        }
        String status = blockers.isEmpty() ? "MAPPED" : codes.stream().distinct().count() == 1 ? codes.getFirst() : "BLOCKED";
        return new MappingResult(status, mappings, blockers, codes, ruleIds, resolved, catalog.configurationVersion());
    }

    private List<Proposal> proposals(BusinessTestUnderstanding.BusinessStep step) {
        String action = normalize(step.action()), context = normalize(step.action() + " " + String.join(" ", step.data()) + " " + step.assertion());
        List<Proposal> values = new ArrayList<>();
        if (containsAny(action, NAVIGATION_VERBS)) { String route = route(context); if (route != null) values.add(new Proposal("Aller a la page EduPilot", List.of(route), NAVIGATION)); }
        if (containsAny(action, VERIFY_VERBS) && containsToken(context, "shell")) values.add(new Proposal("Verifier le shell EduPilot", List.of(), SHELL));
        if (containsAny(action, VERIFY_VERBS) && (containsToken(context, "titre") || containsToken(context, "title"))) {
            String title = step.data().stream().filter(value -> !normalize(value).contains("titre") && !normalize(value).contains("title")).findFirst().orElse(null);
            if (title != null && !title.isBlank()) values.add(new Proposal("Verifier le titre de page", List.of(title), PAGE_TITLE));
        }
        return values;
    }
    private static ProjectRobotKeyword keyword(ProjectRobotCatalogSnapshot catalog, String name) { return catalog.keywords().stream().filter(value -> value.name().equals(name)).findFirst().orElse(null); }
    private static String validateArguments(ProjectRobotKeyword keyword, List<String> data) {
        long required = keyword.arguments().stream().filter(argument -> argument.required()).count();
        if (data.size() < required || data.size() > keyword.arguments().size()) return "arité incompatible avec " + keyword.name();
        for (int index = 0; index < data.size(); index++) { var argument = keyword.arguments().get(index); String value = data.get(index);
            if (value == null || value.isBlank() || value.length() > argument.maxLength() || (!argument.allowedValues().isEmpty() && !argument.allowedValues().contains(value))) return "argument Robot invalide"; }
        return null;
    }
    private static String route(String value) { for (var entry : ROUTES.entrySet()) if (containsPhrase(value, entry.getKey())) return entry.getValue(); return null; }
    private static boolean containsAny(String value, Set<String> tokens) { return tokens.stream().anyMatch(token -> containsToken(value, token)); }
    private static boolean containsToken(String value, String token) { return (" " + value + " ").contains(" " + token + " "); }
    private static boolean containsPhrase(String value, String phrase) { return (" " + value + " ").contains(" " + normalize(phrase) + " "); }
    private static String normalize(String value) { return Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim(); }
    private record Proposal(String keywordName, List<String> data, String ruleId) { }
}
