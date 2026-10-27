package com.scholarmba.ai.robot.specification;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeyword;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Deterministic, versioned semantic rules; never accepts a keyword from the LLM or RAG. */
@Component
public class BusinessToRobotMappingService {
    public static final String RULESET_VERSION = "6.3.6-D6";
    public static final String APPLICATION_OPEN_VIA_NAVIGATION_RULE = "SEMANTIC_APP_OPEN_VIA_NAVIGATION_V1";
    private static final String NAVIGATION = "SEMANTIC_NAVIGATION_V2";
    private static final String PAGE_TITLE = "SEMANTIC_PAGE_TITLE_V2";
    private static final String SHELL = "SEMANTIC_SHELL_V2";
    private static final Set<String> NAVIGATION_VERBS = Set.of("ouvrir", "aller", "naviguer", "acceder", "se rendre");
    private static final Set<String> READ_VERBS = Set.of("consulter", "afficher");
    private static final Set<String> PAGE_MARKERS = Set.of("page", "ecran", "menu", "onglet");
    private static final Set<String> SPECIALIZED_TARGETS = Set.of("formulaire", "fiche", "dossier", "detail");
    private static final Set<String> VERIFY_VERBS = Set.of("verifier", "controler", "valider", "confirmer", "assurer");
    private static final Set<String> DISPLAY_STATES = Set.of(
            "affiche", "affichee", "affiches", "affichees", "visible", "visibles",
            "present", "presente", "presentee", "presents", "presentes");
    private static final List<RouteRule> ROUTES = List.of(
            route("tableau de bord", "/dashboard"), route("dashboard", "/dashboard"),
            route("eleves", "/eleves"), route("eleve", "/eleves"),
            route("classes", "/classes"), route("classe", "/classes"),
            route("enseignants", "/enseignants"), route("enseignant", "/enseignants"),
            route("cours", "/cours"), route("notes", "/notes"), route("note", "/notes"),
            route("absences", "/absences"), route("absence", "/absences"),
            route("bulletins", "/bulletins"), route("bulletin", "/bulletins"),
            route("intelligence artificielle", "/ia"), route("ia", "/ia"),
            route("administration", "/administration"));
    private static final Pattern QUOTED_TITLE = Pattern.compile(
            "(?iu)\\btitre(?:\\s+de\\s+(?:la\\s+)?page)?\\s+[«\"']([^»\"']+)[»\"']");
    private static final Pattern TITLE_BEFORE_VISIBILITY = Pattern.compile(
            "(?iu)\\btitre(?:\\s+de\\s+(?:la\\s+)?page)?\\s+(.+?)\\s+"
                    + "(?:est|soit|doit\\s+[eê]tre)\\s+(?:visible|affich[eé]|pr[eé]sent)\\b");
    private static final Pattern TITLE_AFTER_EXPECTATION = Pattern.compile(
            "(?iu)\\btitre(?:\\s+de\\s+(?:la\\s+)?page)?\\s+"
                    + "(?:est|vaut|correspond\\s+[aà]|doit\\s+[eê]tre)\\s+[«\"']?(.+?)[»\"']?(?:[.;]|$)");
    private final RobotCapabilityRegistry registry;

    public BusinessToRobotMappingService() {
        this(new RobotCapabilityRegistry());
    }

    @Autowired
    public BusinessToRobotMappingService(RobotCapabilityRegistry registry) {
        this.registry = registry;
    }

    public record ResolvedStep(int index, BusinessCapabilityType capabilityType, String keywordName,
                               List<String> data, String ruleId,
                               List<BusinessAssertionReference> assertionReferences) {
        public ResolvedStep {
            data = data == null ? List.of() : List.copyOf(data);
            assertionReferences = assertionReferences == null ? List.of() : List.copyOf(assertionReferences);
        }

        /** Source-compatible constructor for the 6.3.2 internal contract. */
        public ResolvedStep(int index, String keywordName, List<String> data, String ruleId) {
            this(index, null, keywordName, data, ruleId, List.of());
        }

        public int businessStepIndex() { return index; }
        public List<String> arguments() { return data; }
    }

    public record MappingResult(String status, List<String> mappings, List<String> blockers,
                                List<String> blockerCodes, List<String> ruleIds,
                                List<ResolvedStep> resolvedSteps,
                                List<RobotStepMappingDiagnostic> diagnostics,
                                UUID projectId,
                                long catalogVersion,
                                String registryVersion,
                                String mappingRulesetVersion,
                                List<BusinessAssertionReference> unassignedAssertionReferences,
                                List<BusinessAssertionReference> ambiguousAssertionReferences,
                                @JsonIgnore ProjectRobotCatalogSnapshot sourceCatalog) {
        public MappingResult {
            mappings = mappings == null ? List.of() : List.copyOf(mappings);
            blockers = blockers == null ? List.of() : List.copyOf(blockers);
            blockerCodes = blockerCodes == null ? List.of() : List.copyOf(blockerCodes);
            ruleIds = ruleIds == null ? List.of() : List.copyOf(ruleIds);
            resolvedSteps = resolvedSteps == null ? List.of() : List.copyOf(resolvedSteps);
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
            unassignedAssertionReferences = unassignedAssertionReferences == null
                    ? List.of() : List.copyOf(unassignedAssertionReferences);
            ambiguousAssertionReferences = ambiguousAssertionReferences == null
                    ? List.of() : List.copyOf(ambiguousAssertionReferences);
        }

        /** Source-compatible constructor for callers of the 6.3.2 internal contract. */
        public MappingResult(String status, List<String> mappings, List<String> blockers,
                             List<String> blockerCodes, List<String> ruleIds,
                             List<ResolvedStep> resolvedSteps,
                             List<RobotStepMappingDiagnostic> diagnostics, long catalogVersion) {
            this(status, mappings, blockers, blockerCodes, ruleIds, resolvedSteps, diagnostics,
                    null, catalogVersion, RobotCapabilityRegistry.REGISTRY_VERSION, RULESET_VERSION,
                    List.of(), List.of(), null);
        }

        /** Existing API value retained while precise states are exposed additively. */
        public String legacyStatus() {
            return switch (status) {
                case "CAPABILITY_MISSING" -> "CAPABILITY_NOT_CERTIFIED";
                case "AMBIGUOUS" -> "MAPPING_AMBIGUOUS";
                case "ARGUMENT_INVALID" -> "MAPPING_ARGUMENT_INVALID";
                default -> status;
            };
        }

        public long catalogConfigurationVersion() { return catalogVersion; }
    }

    /** Source-compatible entry point for focused mapping tests with a complete understanding. */
    public MappingResult map(BusinessTestUnderstanding understanding, ProjectRobotCatalogSnapshot catalog) {
        return map(understanding, catalog, "COMPLETE");
    }

    public MappingResult map(BusinessTestUnderstanding understanding, ProjectRobotCatalogSnapshot catalog,
                             String understandingStatus) {
        if (!"COMPLETE".equals(understandingStatus) || understanding == null) {
            List<RobotStepMappingDiagnostic> diagnostics = new ArrayList<>();
            if (understanding != null) for (int index = 0; index < understanding.steps().size(); index++) {
                diagnostics.add(new RobotStepMappingDiagnostic(index, RobotStepMappingDiagnostic.Status.NOT_EVALUATED,
                        null, null, null, "Compréhension métier non complète : mapping non évalué"));
            }
            return result("NOT_EVALUATED", List.of(), List.of(), List.of(), List.of(), List.of(), diagnostics,
                    List.of(), List.of(), catalog);
        }
        if (catalog == null) {
            return result("NOT_EVALUATED", List.of(), List.of("Catalogue absent"),
                    List.of("MAPPING_INPUT_MISSING"), List.of(), List.of(), List.of(),
                    List.of(), List.of(), null);
        }

        List<String> mappings = new ArrayList<>(), blockers = new ArrayList<>(), codes = new ArrayList<>(), ruleIds = new ArrayList<>();
        List<ResolvedStep> resolved = new ArrayList<>();
        List<RobotStepMappingDiagnostic> diagnostics = new ArrayList<>();
        for (int index = 0; index < understanding.steps().size(); index++) {
            var step = understanding.steps().get(index);
            CapabilityProposal applicationOpenCoverage = applicationOpenViaNextNavigation(
                    index, understanding.steps(), understanding.assertions(), catalog);
            List<CapabilityProposal> proposals = applicationOpenCoverage == null
                    ? proposals(index, step, understanding.assertions()) : List.of(applicationOpenCoverage);
            if (proposals.size() > 1) {
                diagnostics.add(diagnostic(index, RobotStepMappingDiagnostic.Status.AMBIGUOUS, null, null, null,
                        "Plusieurs capacités métier correspondent à la même étape"));
                block(index, "AMBIGUOUS", "correspondance de capacité ambiguë", codes, blockers);
                continue;
            }

            CapabilityProposal proposal = proposals.getFirst();
            if (proposal.request().type() == BusinessCapabilityType.UNSUPPORTED) {
                diagnostics.add(diagnostic(index, RobotStepMappingDiagnostic.Status.CAPABILITY_MISSING,
                        proposal.request(), null, proposal.ruleId(), "Capacité métier non couverte"));
                block(index, "CAPABILITY_MISSING", "capacité métier non couverte", codes, blockers);
                continue;
            }

            if (proposal.request().arguments().isEmpty() && proposal.requiresArgument()) {
                diagnostics.add(diagnostic(index, RobotStepMappingDiagnostic.Status.ARGUMENT_INVALID,
                        proposal.request(), null, proposal.ruleId(), "Argument métier requis absent"));
                block(index, "ARGUMENT_INVALID", "argument métier requis absent", codes, blockers);
                continue;
            }

            RobotCapabilityRegistry.Binding binding = registry.binding(proposal.request().type()).orElse(null);
            if (binding == null) {
                diagnostics.add(diagnostic(index, RobotStepMappingDiagnostic.Status.CAPABILITY_MISSING,
                        proposal.request(), null, proposal.ruleId(), "Capacité absente du registre déterministe"));
                block(index, "CAPABILITY_MISSING", "capacité absente du registre déterministe", codes, blockers);
                continue;
            }

            List<ProjectRobotKeyword> matchingKeywords = keywords(catalog, binding.keywordName());
            if (matchingKeywords.isEmpty()) {
                diagnostics.add(diagnostic(index, RobotStepMappingDiagnostic.Status.CAPABILITY_MISSING,
                        proposal.request(), null, proposal.ruleId(), "Capacité absente du catalogue du projet"));
                block(index, "CAPABILITY_MISSING", "capacité absente du catalogue du projet", codes, blockers);
                continue;
            }
            if (matchingKeywords.size() > 1) {
                diagnostics.add(diagnostic(index, RobotStepMappingDiagnostic.Status.AMBIGUOUS,
                        proposal.request(), null, proposal.ruleId(), "Plusieurs mots-clés du catalogue correspondent à la capacité"));
                block(index, "AMBIGUOUS", "plusieurs mots-clés du catalogue correspondent", codes, blockers);
                continue;
            }

            ProjectRobotKeyword keyword = matchingKeywords.getFirst();
            String problem = registry.validateSignature(binding, keyword);
            if (problem == null) problem = registry.validateValues(binding, keyword, proposal.request().arguments());
            if (problem != null) {
                diagnostics.add(diagnostic(index, RobotStepMappingDiagnostic.Status.ARGUMENT_INVALID,
                        proposal.request(), keyword.name(), proposal.ruleId(), problem));
                block(index, "ARGUMENT_INVALID", problem, codes, blockers);
                continue;
            }

            mappings.add("steps[" + index + "] -> " + keyword.name());
            ruleIds.add(proposal.ruleId());
            resolved.add(new ResolvedStep(index, proposal.request().type(), keyword.name(),
                    proposal.request().arguments(), proposal.ruleId(), proposal.assertionReferences()));
            diagnostics.add(diagnostic(index, RobotStepMappingDiagnostic.Status.MAPPED,
                    proposal.request(), keyword.name(), proposal.ruleId(),
                    APPLICATION_OPEN_VIA_NAVIGATION_RULE.equals(proposal.ruleId())
                            ? "Ouverture couverte explicitement par la navigation de l'étape métier suivante"
                            : "Capacité résolue dans le catalogue actif du projet"));
        }
        String status = diagnostics.stream().map(RobotStepMappingDiagnostic::status)
                .filter(value -> value != RobotStepMappingDiagnostic.Status.MAPPED)
                .map(Enum::name).findFirst().orElse("MAPPED");
        AssertionAllocation allocation = allocateAssertions(understanding, resolved);
        return result(status, mappings, blockers, codes, ruleIds, resolved, diagnostics,
                allocation.unassigned(), allocation.ambiguous(), catalog);
    }

    private List<CapabilityProposal> proposals(int index, BusinessTestUnderstanding.BusinessStep step,
                                               List<String> globalAssertions) {
        String action = normalize(step.action());
        String inputContext = normalize(step.action() + " " + String.join(" ", step.data()));
        String observationContext = normalize(step.action() + " " + nullToEmpty(step.assertion()));
        List<CapabilityProposal> values = new ArrayList<>();

        boolean strongNavigation = containsAny(action, NAVIGATION_VERBS);
        boolean explicitReadNavigation = containsAny(action, READ_VERBS) && containsAny(action, PAGE_MARKERS);
        boolean specializedTarget = containsAny(action, SPECIALIZED_TARGETS);
        if ((strongNavigation || explicitReadNavigation) && !specializedTarget) {
            List<String> routes = routes(inputContext);
            if (routes.isEmpty() && containsAny(action, PAGE_MARKERS))
            values.add(proposal(index, BusinessCapabilityType.NAVIGATION, "page", List.of(),
                        NAVIGATION, true));
            else for (String route : routes) values.add(proposal(index, BusinessCapabilityType.NAVIGATION, "page",
                    List.of(route), NAVIGATION, true));
        }

        List<BusinessAssertionReference> shellReferences = shellAssertionReferences(index, step, globalAssertions);
        boolean shellRequested = isShellDisplayAssertion(observationContext)
                || globalAssertions != null && globalAssertions.stream().anyMatch(BusinessToRobotMappingService::isShellDisplayAssertion);
        if (containsAny(action, VERIFY_VERBS) && shellRequested) {
            values.add(proposal(index, BusinessCapabilityType.SHELL_VERIFICATION, "shell", List.of(),
                    SHELL, false, shellReferences));
        }

        if (containsAny(action, VERIFY_VERBS)
                && (containsToken(observationContext, "titre") || containsToken(action, "title"))) {
            List<TitleMatch> titles = titles(index, step, globalAssertions);
            if (titles.isEmpty()) values.add(proposal(index, BusinessCapabilityType.PAGE_TITLE_VERIFICATION,
                    "pageTitle", List.of(), PAGE_TITLE, true));
            else for (TitleMatch title : titles) values.add(proposal(index, BusinessCapabilityType.PAGE_TITLE_VERIFICATION,
                    "pageTitle", List.of(title.value()), PAGE_TITLE, true, title.references()));
        }

        if (values.isEmpty()) values.add(proposal(index, BusinessCapabilityType.UNSUPPORTED, "unsupported",
                List.of(), null, false));
        return List.copyOf(values);
    }

    /**
     * An application-open step is covered only when the immediately following navigation resolves
     * to an active, signature-valid project keyword and allowed route. It reuses that navigation
     * instruction rather than inventing a setup or adding a duplicate Robot action.
     */
    private CapabilityProposal applicationOpenViaNextNavigation(
            int index, List<BusinessTestUnderstanding.BusinessStep> steps,
            List<String> globalAssertions, ProjectRobotCatalogSnapshot catalog) {
        if (index + 1 >= steps.size() || !isEduPilotApplicationOpen(steps.get(index).action())) return null;
        List<CapabilityProposal> next = proposals(index + 1, steps.get(index + 1), globalAssertions);
        if (next.size() != 1 || next.getFirst().request().type() != BusinessCapabilityType.NAVIGATION
                || next.getFirst().request().arguments().size() != 1) return null;
        CapabilityProposal navigation = next.getFirst();
        RobotCapabilityRegistry.Binding binding = registry.binding(BusinessCapabilityType.NAVIGATION).orElse(null);
        if (binding == null) return null;
        List<ProjectRobotKeyword> matching = keywords(catalog, binding.keywordName());
        if (matching.size() != 1) return null;
        ProjectRobotKeyword keyword = matching.getFirst();
        if (registry.validateSignature(binding, keyword) != null
                || registry.validateValues(binding, keyword, navigation.request().arguments()) != null) return null;
        return proposal(index, BusinessCapabilityType.NAVIGATION, "application",
                navigation.request().arguments(), APPLICATION_OPEN_VIA_NAVIGATION_RULE, false);
    }

    private static boolean isEduPilotApplicationOpen(String action) {
        String normalized = normalize(action);
        return containsAny(normalized, Set.of("ouvrir", "lancer", "demarrer"))
                && containsToken(normalized, "application") && containsToken(normalized, "edupilot");
    }

    private static List<TitleMatch> titles(int stepIndex, BusinessTestUnderstanding.BusinessStep step,
                                           List<String> globalAssertions) {
        Map<String, List<BusinessAssertionReference>> titles = new LinkedHashMap<>();
        String stepTitle = extractTitle(step.assertion(), step.action(), true);
        if (stepTitle != null) addTitle(titles, stepTitle,
                new BusinessAssertionReference(AssertionScope.STEP, stepIndex));
        if (globalAssertions != null) for (int assertionIndex = 0; assertionIndex < globalAssertions.size(); assertionIndex++) {
            String assertion = globalAssertions.get(assertionIndex);
            String globalTitle = extractTitle(assertion, step.action(), false);
            if (globalTitle != null) addTitle(titles, globalTitle,
                    new BusinessAssertionReference(AssertionScope.GLOBAL, assertionIndex));
        }
        return titles.entrySet().stream().map(entry -> new TitleMatch(entry.getKey(), entry.getValue())).toList();
    }

    private static void addTitle(Map<String, List<BusinessAssertionReference>> titles, String title,
                                 BusinessAssertionReference reference) {
        titles.computeIfAbsent(title, ignored -> new ArrayList<>()).add(reference);
    }

    private static String extractTitle(String assertion, String action, boolean allowBareAssertion) {
        if (assertion == null || assertion.isBlank()) return null;
        for (Pattern pattern : List.of(QUOTED_TITLE, TITLE_BEFORE_VISIBILITY, TITLE_AFTER_EXPECTATION)) {
            Matcher matcher = pattern.matcher(assertion.trim());
            if (matcher.find()) {
                String title = cleanTitle(matcher.group(1));
                if (title != null && !genericTitleAssertion(normalize(title))) return title;
            }
        }
        String normalizedAssertion = normalize(assertion);
        if (allowBareAssertion && containsToken(normalize(action), "titre") && !containsToken(normalizedAssertion, "titre")
                && !genericTitleAssertion(normalizedAssertion)) return cleanTitle(assertion);
        return null;
    }

    private static String cleanTitle(String value) {
        if (value == null) return null;
        String title = value.trim().replaceAll("^[«\"']+|[»\"']+$", "").trim();
        return title.isBlank() ? null : title;
    }

    private static boolean genericTitleAssertion(String value) {
        return value.isBlank() || value.matches(".*\\b(?:visible|affiche|present|correct|conforme)\\b.*");
    }

    private static CapabilityProposal proposal(int index, BusinessCapabilityType type, String target,
                                               List<String> arguments, String ruleId,
                                               boolean requiresArgument) {
        return new CapabilityProposal(new BusinessCapabilityRequest(index, type, target, arguments),
                ruleId, requiresArgument, List.of());
    }

    private static CapabilityProposal proposal(int index, BusinessCapabilityType type, String target,
                                               List<String> arguments, String ruleId,
                                               boolean requiresArgument,
                                               List<BusinessAssertionReference> assertionReferences) {
        return new CapabilityProposal(new BusinessCapabilityRequest(index, type, target, arguments),
                ruleId, requiresArgument, assertionReferences);
    }

    private static RobotStepMappingDiagnostic diagnostic(int index, RobotStepMappingDiagnostic.Status status,
                                                         BusinessCapabilityRequest capability, String keywordName,
                                                         String ruleId, String message) {
        return new RobotStepMappingDiagnostic(index, status, capability, keywordName, ruleId, message);
    }

    private static void block(int index, String code, String message, List<String> codes, List<String> blockers) {
        codes.add(code);
        blockers.add("steps[" + index + "]: " + message);
    }

    private static List<ProjectRobotKeyword> keywords(ProjectRobotCatalogSnapshot catalog, String name) {
        if (name == null) return List.of();
        return catalog.keywords().stream().filter(value -> value.name().equals(name)).toList();
    }

    private static List<String> routes(String value) {
        LinkedHashSet<String> routes = new LinkedHashSet<>();
        for (RouteRule rule : ROUTES) if (containsPhrase(value, rule.phrase())) routes.add(rule.route());
        return List.copyOf(routes);
    }

    private static RouteRule route(String phrase, String route) { return new RouteRule(phrase, route); }
    private static boolean containsAny(String value, Set<String> tokens) { return tokens.stream().anyMatch(token -> containsToken(value, token)); }
    private static boolean containsToken(String value, String token) { return (" " + value + " ").contains(" " + token + " "); }
    private static boolean containsPhrase(String value, String phrase) { return (" " + value + " ").contains(" " + normalize(phrase) + " "); }
    private static String normalize(String value) { return Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim(); }
    private static String nullToEmpty(String value) { return value == null ? "" : value; }

    private static List<BusinessAssertionReference> shellAssertionReferences(
            int stepIndex, BusinessTestUnderstanding.BusinessStep step, List<String> globalAssertions) {
        List<BusinessAssertionReference> references = new ArrayList<>();
        if (isShellDisplayAssertion(normalize(step.assertion())))
            references.add(new BusinessAssertionReference(AssertionScope.STEP, stepIndex));
        if (globalAssertions != null) for (int index = 0; index < globalAssertions.size(); index++)
            if (isShellDisplayAssertion(normalize(globalAssertions.get(index))))
                references.add(new BusinessAssertionReference(AssertionScope.GLOBAL, index));
        return List.copyOf(references);
    }

    /** The certified shell keyword checks the EduPilot product brand and its primary navigation. */
    private static boolean isShellDisplayAssertion(String value) {
        String normalized = normalize(value);
        return containsToken(normalized, "shell")
                || containsToken(normalized, "interface") && containsToken(normalized, "edupilot")
                && containsAny(normalized, DISPLAY_STATES);
    }

    private static AssertionAllocation allocateAssertions(BusinessTestUnderstanding understanding,
                                                           List<ResolvedStep> resolved) {
        Map<BusinessAssertionReference, Integer> allocations = new LinkedHashMap<>();
        resolved.stream().flatMap(step -> step.assertionReferences().stream())
                .forEach(reference -> allocations.merge(reference, 1, Integer::sum));
        LinkedHashSet<BusinessAssertionReference> executable = new LinkedHashSet<>();
        for (int index = 0; index < understanding.steps().size(); index++) {
            var step = understanding.steps().get(index);
            if (isExecutableAssertion(step.assertion(), step.action()))
                executable.add(new BusinessAssertionReference(AssertionScope.STEP, index));
        }
        for (int index = 0; index < understanding.assertions().size(); index++)
            if (isExecutableAssertion(understanding.assertions().get(index), ""))
                executable.add(new BusinessAssertionReference(AssertionScope.GLOBAL, index));
        List<BusinessAssertionReference> unassigned = executable.stream()
                .filter(reference -> !allocations.containsKey(reference)).toList();
        List<BusinessAssertionReference> ambiguous = allocations.entrySet().stream()
                .filter(entry -> entry.getValue() > 1).map(Map.Entry::getKey).toList();
        return new AssertionAllocation(unassigned, ambiguous);
    }

    private static boolean isExecutableAssertion(String assertion, String action) {
        if (assertion == null || assertion.isBlank()) return false;
        if (extractTitle(assertion, action, true) != null) return true;
        return isShellDisplayAssertion(assertion);
    }

    private static MappingResult result(String status, List<String> mappings, List<String> blockers,
                                        List<String> blockerCodes, List<String> ruleIds,
                                        List<ResolvedStep> resolvedSteps,
                                        List<RobotStepMappingDiagnostic> diagnostics,
                                        List<BusinessAssertionReference> unassigned,
                                        List<BusinessAssertionReference> ambiguous,
                                        ProjectRobotCatalogSnapshot catalog) {
        return new MappingResult(status, mappings, blockers, blockerCodes, ruleIds, resolvedSteps, diagnostics,
                catalog == null ? null : catalog.projectId(), catalog == null ? 0 : catalog.configurationVersion(),
                RobotCapabilityRegistry.REGISTRY_VERSION, RULESET_VERSION, unassigned, ambiguous, catalog);
    }

    private record CapabilityProposal(BusinessCapabilityRequest request, String ruleId,
                                      boolean requiresArgument,
                                      List<BusinessAssertionReference> assertionReferences) {
        private CapabilityProposal {
            assertionReferences = assertionReferences == null ? List.of() : List.copyOf(assertionReferences);
        }
    }
    private record TitleMatch(String value, List<BusinessAssertionReference> references) {
        private TitleMatch { references = List.copyOf(references); }
    }
    private record AssertionAllocation(List<BusinessAssertionReference> unassigned,
                                       List<BusinessAssertionReference> ambiguous) { }
    private record RouteRule(String phrase, String route) { }
}
