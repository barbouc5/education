package com.scholarmba.ai.robot.specification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scholarmba.ai.ollama.OllamaClient;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeyword;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeywordArgument;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import com.scholarmba.ai.robot.exception.MalformedOllamaResponseException;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class TestSpecificationAnalysisService {
    private static final Logger LOGGER = LoggerFactory.getLogger(TestSpecificationAnalysisService.class);
    private final OllamaClient ollama;
    private final ObjectMapper json;
    private final ProjectRobotCatalogService catalogs;
    private final TestSpecificationPromptBuilder prompts;
    private final BusinessUnderstandingPromptBuilder understandingPrompts;
    private final BusinessUnderstandingValidator understandingValidator;
    private final BusinessToRobotMappingService mappingService;
    private final DeterministicRobotPlanAssembler planAssembler;
    private final BusinessKnowledgeRetrievalService retrieval;
    private final boolean ragEnabled;
    private final int ragLimit;

    @Autowired
    public TestSpecificationAnalysisService(OllamaClient ollama, ObjectMapper json,
                                            ProjectRobotCatalogService catalogs,
                                            TestSpecificationPromptBuilder prompts,
                                            BusinessUnderstandingPromptBuilder understandingPrompts,
                                            BusinessUnderstandingValidator understandingValidator,
                                            BusinessToRobotMappingService mappingService,
                                            DeterministicRobotPlanAssembler planAssembler,
                                            BusinessKnowledgeRetrievalService retrieval,
                                            @Value("${edupilot.business-rag.enabled:false}") boolean ragEnabled,
                                            @Value("${edupilot.business-rag.max-results:6}") int ragLimit) {
        this.ollama = ollama; this.json = json; this.catalogs = catalogs; this.prompts = prompts;
        this.understandingPrompts = understandingPrompts; this.understandingValidator = understandingValidator; this.mappingService = mappingService;
        this.planAssembler = planAssembler;
        this.retrieval = retrieval; this.ragEnabled = ragEnabled; this.ragLimit = Math.max(1, ragLimit);
    }

    /** Source-compatible constructor for the 6.3.3 analysis service contract. */
    public TestSpecificationAnalysisService(OllamaClient ollama, ObjectMapper json,
                                            ProjectRobotCatalogService catalogs,
                                            TestSpecificationPromptBuilder prompts,
                                            BusinessUnderstandingPromptBuilder understandingPrompts,
                                            BusinessUnderstandingValidator understandingValidator,
                                            BusinessToRobotMappingService mappingService,
                                            BusinessKnowledgeRetrievalService retrieval,
                                            boolean ragEnabled, int ragLimit) {
        this(ollama, json, catalogs, prompts, understandingPrompts, understandingValidator, mappingService,
                new DeterministicRobotPlanAssembler(new RobotCapabilityRegistry(), new RobotPlanValidator()),
                retrieval, ragEnabled, ragLimit);
    }

    /** Compatibility constructor used by focused unit tests; RAG remains explicitly off. */
    TestSpecificationAnalysisService(OllamaClient ollama, ObjectMapper json, ProjectRobotCatalogService catalogs,
                                     TestSpecificationPromptBuilder prompts, BusinessUnderstandingPromptBuilder understandingPrompts,
                                     BusinessUnderstandingValidator understandingValidator, BusinessToRobotMappingService mappingService) {
        this(ollama, json, catalogs, prompts, understandingPrompts, understandingValidator, mappingService, null, false, 6);
    }

    public record AnalysisEvidence(TestSpecificationResponse response, String request,
            BusinessTestUnderstanding understanding, BusinessUnderstandingValidationResult validation,
            ProjectRobotCatalogSnapshot catalog) { }

    public TestSpecificationResponse analyze(UUID projectId, String request) {
        return analyzeWithEvidence(projectId, request).response();
    }

    /** Server-only evidence for the persistent preview flow; never deserialized from a client. */
    public AnalysisEvidence analyzeWithEvidence(UUID projectId, String request) {
        if (request == null || request.trim().length() < 10 || request.length() > 4000)
            throw new IllegalArgumentException("La demande métier doit contenir entre 10 et 4000 caractères");
        ProjectRobotCatalogSnapshot catalog = catalogs.loadRequiredForGeneration(projectId);
        long retrievalStarted = System.nanoTime();
        List<BusinessKnowledge> knowledge = ragEnabled ? retrieval.retrieve(catalog, request.trim(), ragLimit) : List.of();
        long retrievalDurationMs = (System.nanoTime() - retrievalStarted) / 1_000_000;
        String raw = ollama.generateJson(understandingPrompts.build(request.trim(), knowledge));
        String normalized = normalizeJson(raw);
        try {
            JsonNode tree = json.reader()
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(normalized);
            if (tree == null || !tree.isObject()) throw new IllegalArgumentException("Réponse JSON racine invalide");
            // Legacy model output is accepted structurally, but its Robot candidates are never trusted.
            BusinessTestUnderstanding understanding = promoteStepAssertions(json.treeToValue(
                    normalizeUnderstandingListFields(withoutRobotCandidates(tree)), BusinessTestUnderstanding.class));
            var validation = understandingValidator.validate(understanding, request.trim());
            var mapping = mappingService.map(understanding, catalog, validation.status());
            List<TestSpecificationIssue> issues = new ArrayList<>(validation.issues());
            for (int index = 0; index < mapping.blockers().size(); index++) {
                String code = index < mapping.blockerCodes().size() ? mapping.blockerCodes().get(index) : "ROBOT_MAPPING_BLOCKED";
                issues.add(issue(code, "mapping", mapping.blockers().get(index)));
                String legacyCode = legacyMappingIssueCode(code);
                if (!legacyCode.equals(code)) issues.add(issue(legacyCode, "mapping", mapping.blockers().get(index)));
                // Kept for clients and tests that already consume the generic mapping family.
                if (!"ROBOT_MAPPING_BLOCKED".equals(code)) issues.add(issue("ROBOT_MAPPING_BLOCKED", "mapping", mapping.blockers().get(index)));
            }
            List<TestSpecificationResponse.KeywordCandidateResponse> candidates = new ArrayList<>();
            mapping.mappings().forEach(value -> catalog.keywords().stream().filter(k -> value.endsWith(" -> " + k.name())).findFirst().ifPresent(k -> candidates.add(toResponse(k, catalog.configurationVersion()))));
            BusinessTestSpecification compatibility = new BusinessTestSpecification(understanding.intent(), understanding.preconditions(),
                    toMappedCompatibilitySteps(understanding, mapping),
                    understanding.testData(), understanding.assertions(), understanding.ambiguities(), understanding.assumptions(), List.of());
            RobotPlanAssemblyResult assembly = planAssembler.assemble(understanding, validation, mapping, catalog);
            boolean allowed = assembly.status() == RobotPlanAssemblyStatus.ASSEMBLED
                    && issues.stream().noneMatch(TestSpecificationIssue::blocking);
            var response = new TestSpecificationResponse(projectId, catalog.configurationVersion(), compatibility, candidates, issues, allowed,
                    validation.status(), mapping.legacyStatus(), validation.clarificationQuestions(), mapping.ruleIds(), ragEnabled,
                    knowledge.size(), knowledge.stream().map(BusinessKnowledge::id).toList(), retrievalDurationMs,
                    mapping.status(), mapping.diagnostics(), assembly);
            return new AnalysisEvidence(response, request.trim(), understanding, validation, catalog);
        } catch (Exception exception) {
            logMalformedResponse(raw, normalized, exception);
            throw new MalformedOllamaResponseException("Spécification IA JSON invalide", exception);
        }
    }

    static JsonNode withoutRobotCandidates(JsonNode source) {
        JsonNode sanitized = source.deepCopy();
        removeRobotCandidates(sanitized);
        return sanitized;
    }

    private static void removeRobotCandidates(JsonNode value) {
        if (value == null) return;
        if (value.isObject()) {
            ObjectNode object = (ObjectNode) value;
            object.remove(List.of("keywordCandidate", "keywordCandidates"));
            object.elements().forEachRemaining(TestSpecificationAnalysisService::removeRobotCandidates);
        } else if (value.isArray()) {
            value.elements().forEachRemaining(TestSpecificationAnalysisService::removeRobotCandidates);
        }
    }

    /** Lossless normalization: only copies already-produced, nonblank step observations when the global list is absent. */
    static BusinessTestUnderstanding promoteStepAssertions(BusinessTestUnderstanding source) {
        if (source == null || !source.assertions().isEmpty()) return source;
        List<String> values = source.steps().stream().map(BusinessTestUnderstanding.BusinessStep::assertion)
                .filter(value -> value != null && !value.isBlank()).distinct().toList();
        if (values.isEmpty()) return source;
        return new BusinessTestUnderstanding(source.intent(), source.preconditions(), source.steps(), source.testData(), values,
                source.ambiguities(), source.clarificationQuestions(), source.assumptions(), source.missingInformation());
    }

    /** Copies an explicit global assertion to a sole blank step; it never creates a new business fact. */
    static BusinessTestUnderstanding alignAssertions(BusinessTestUnderstanding source) {
        BusinessTestUnderstanding promoted = promoteStepAssertions(source);
        if (promoted == null || promoted.steps().size() != 1 || promoted.assertions().isEmpty()
                || (promoted.steps().getFirst().assertion() != null && !promoted.steps().getFirst().assertion().isBlank())) return promoted;
        var step = promoted.steps().getFirst();
        var aligned = new BusinessTestUnderstanding.BusinessStep(step.action(), step.data(), String.join(" ; ", promoted.assertions()));
        return new BusinessTestUnderstanding(promoted.intent(), promoted.preconditions(), List.of(aligned), promoted.testData(),
                promoted.assertions(), promoted.ambiguities(), promoted.clarificationQuestions(), promoted.assumptions(), promoted.missingInformation());
    }

    private static List<BusinessTestStep> toMappedCompatibilitySteps(BusinessTestUnderstanding understanding,
                                                                       BusinessToRobotMappingService.MappingResult mapping) {
        Map<Integer, BusinessToRobotMappingService.ResolvedStep> resolved = new LinkedHashMap<>();
        mapping.resolvedSteps().forEach(step -> resolved.put(step.index(), step));
        List<BusinessTestStep> values = new ArrayList<>();
        for (int index = 0; index < understanding.steps().size(); index++) {
            var step = understanding.steps().get(index); var match = resolved.get(index);
            values.add(new BusinessTestStep(step.action(), match == null ? step.data() : match.data(), step.assertion(),
                    match == null ? null : match.keywordName()));
        }
        return values;
    }

    /** Removes only a complete Markdown JSON fence; it never fills or changes business data. */
    static String normalizeJson(String raw) {
        if (raw == null) return "";
        String value = raw.trim();
        if (value.startsWith("```") && value.endsWith("```")) {
            int firstLineEnd = value.indexOf('\n');
            if (firstLineEnd > 0) {
                value = value.substring(firstLineEnd + 1, value.length() - 3).trim();
            }
        }
        return value;
    }

    /**
     * Keeps the semantic schema strict while accepting the only lossless legacy
     * representation: a single JSON string for a one-item data array. Values
     * are never coerced, so malformed model output cannot become a business fact.
     */
    static JsonNode normalizeUnderstandingListFields(JsonNode tree) throws InvalidFormatException {
        if (tree == null || !tree.isObject()) return tree;
        ObjectNode normalized = ((ObjectNode) tree).deepCopy();
        for (String field : List.of("preconditions", "testData", "assertions", "ambiguities", "clarificationQuestions", "assumptions", "missingInformation"))
            normalizeStringListField(normalized, field);
        JsonNode sourceSteps = normalized.get("steps");
        if (sourceSteps == null) return normalized; // Backward-compatible absence: record constructor supplies List.of().
        if (sourceSteps.isNull() || !sourceSteps.isArray()) throw invalidListField("steps", sourceSteps);
        ArrayNode steps = (ArrayNode) sourceSteps;
        for (int index = 0; index < steps.size(); index++) {
            JsonNode step = steps.get(index);
            if (!step.isObject()) throw invalidListField("steps[" + index + "]", step);
            normalizeStepData((ObjectNode) step, index);
        }
        return normalized;
    }

    /** Compatibility name retained for focused tests of step data. */
    static JsonNode normalizeUnderstandingStepData(JsonNode tree) throws InvalidFormatException {
        return normalizeUnderstandingListFields(tree);
    }

    private static void normalizeStringListField(ObjectNode source, String field) throws InvalidFormatException {
        JsonNode value = source.get(field);
        if (value == null) return; // Absent optional list means no value, never an invented value.
        if (value.isTextual()) {
            source.putArray(field).add(value.textValue()); // Explicitly permitted singleton-list compatibility.
            return;
        }
        if (value.isNull() || !value.isArray()) throw invalidListField(field, value);
        for (JsonNode item : value) if (!item.isTextual()) throw invalidListField(field, item);
    }

    private static void normalizeStepData(ObjectNode step, int index) throws InvalidFormatException {
        JsonNode data = step.get("data");
        if (data == null || data.isNull()) throw invalidListField("steps[" + index + "].data", data);
        if (data.isTextual()) {
            step.putArray("data").add(data.textValue());
            return;
        }
        if (!data.isArray()) throw invalidListField("steps[" + index + "].data", data);
        for (JsonNode value : data) if (!value.isTextual()) throw invalidListField("steps[" + index + "].data", value);
    }

    private static InvalidFormatException invalidListField(String field, JsonNode value) {
        String received = value == null ? "missing" : value.getNodeType().name();
        return InvalidFormatException.from(null,
                field + " must be a JSON array of strings; received " + received,
                received, List.class);
    }

    private void logMalformedResponse(String raw, String normalized, Exception exception) {
        String rawValue = raw == null ? "null" : raw;
        String digest = sha256(rawValue);
        String reason = exception.getClass().getSimpleName();
        String category = malformedResponseCategory(exception);
        String path = exception instanceof JsonMappingException mapping ? mapping.getPathReference() : "";
        String diagnostic = "";
        if (exception instanceof InvalidFormatException invalid) {
            diagnostic = "invalid-format target=" + invalid.getTargetType().getTypeName();
            String original = invalid.getOriginalMessage();
            if (original != null && original.contains(" must be a JSON array of strings")) diagnostic += " rule=" + original;
        }
        LOGGER.warn("Ollama specification response rejected: category={}, reason={}, rawLength={}, normalizedLength={}, sha256={}, path={}, diagnostic={}",
                category, reason, rawValue.length(), normalized.length(), digest, path, diagnostic);
    }

    /** Safe internal categories: no prompt, response content, business data, URL, model or secret is logged. */
    static String malformedResponseCategory(Exception exception) {
        if (exception instanceof InvalidFormatException || exception instanceof JsonMappingException) return "JSON_STRUCTURE";
        if (exception instanceof JsonProcessingException) return "JSON_PARSE";
        if (exception instanceof IllegalArgumentException value && "Réponse JSON racine invalide".equals(value.getMessage())) return "JSON_ROOT";
        return "PIPELINE";
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(64);
            for (byte item : digest) result.append(String.format("%02x", item));
            return result.toString();
        } catch (NoSuchAlgorithmException exception) {
            return "unavailable";
        }
    }

    TestSpecificationResponse validate(UUID projectId, ProjectRobotCatalogSnapshot catalog, BusinessTestSpecification spec) {
        List<TestSpecificationIssue> issues = new ArrayList<>();
        if (blank(spec.intent())) issues.add(issue("INTENT_REQUIRED", "intent", "L'objectif métier est absent"));
        if (spec.steps().isEmpty()) issues.add(issue("STEPS_REQUIRED", "steps", "Aucune action n'est proposée"));
        if (spec.assertions().isEmpty()) issues.add(issue("ASSERTIONS_REQUIRED", "assertions", "Aucun résultat attendu global n'est fourni"));
        Map<String, ProjectRobotKeyword> byName = new LinkedHashMap<>();
        catalog.keywords().forEach(keyword -> byName.put(keyword.name(), keyword));
        List<TestSpecificationResponse.KeywordCandidateResponse> candidates = new ArrayList<>();
        LinkedHashSet<String> proposedCandidates = new LinkedHashSet<>(spec.keywordCandidates());
        spec.steps().stream().map(BusinessTestStep::keywordCandidate).filter(value -> !blank(value)).forEach(proposedCandidates::add);
        for (String candidate : proposedCandidates) {
            ProjectRobotKeyword keyword = byName.get(candidate);
            if (keyword == null) issues.add(issue("KEYWORD_NOT_IN_CATALOG", "keywordCandidates", "Mot-clé absent du catalogue : " + candidate));
            else candidates.add(toResponse(keyword, catalog.configurationVersion()));
        }
        for (int index = 0; index < spec.steps().size(); index++) {
            BusinessTestStep step = spec.steps().get(index);
            String field = "steps[" + index + "]";
            if (blank(step.action())) issues.add(issue("STEP_ACTION_REQUIRED", field + ".action", "Action absente"));
            if (blank(step.assertion())) issues.add(issue("STEP_ASSERTION_REQUIRED", field + ".assertion", "Assertion attendue absente"));
            ProjectRobotKeyword keyword = byName.get(step.keywordCandidate());
            if (keyword == null) {
                issues.add(issue("STEP_KEYWORD_NOT_IN_CATALOG", field + ".keywordCandidate", "Mot-clé candidat absent du catalogue"));
            } else {
                long required = keyword.arguments().stream().filter(ProjectRobotKeywordArgument::required).count();
                if (step.data().size() < required || step.data().size() > keyword.arguments().size())
                    issues.add(issue("KEYWORD_ARGUMENT_COUNT", field + ".data", "Nombre de données incompatible avec la signature de " + keyword.name()));
                else validateArguments(step, keyword, field, issues);
            }
            if (step.data().isEmpty() && !blank(step.action()) && step.action().toLowerCase().contains("saisir"))
                issues.add(issue("TEST_DATA_MISSING", field + ".data", "Une action de saisie nécessite une donnée explicite"));
        }
        for (String ambiguity : spec.ambiguities()) {
            if (!blank(ambiguity)) issues.add(issue("AMBIGUITY", "ambiguities", ambiguity));
        }
        boolean allowed = issues.stream().noneMatch(TestSpecificationIssue::blocking);
        return new TestSpecificationResponse(projectId, catalog.configurationVersion(), spec, candidates, issues, allowed);
    }

    private static void validateArguments(BusinessTestStep step, ProjectRobotKeyword keyword, String field,
                                          List<TestSpecificationIssue> issues) {
        for (int position = 0; position < step.data().size(); position++) {
            String value = step.data().get(position);
            ProjectRobotKeywordArgument argument = keyword.arguments().get(position);
            if (blank(value)) {
                issues.add(issue("KEYWORD_ARGUMENT_REQUIRED", field + ".data[" + position + "]", "Valeur de paramètre absente"));
                continue;
            }
            if (value.length() > argument.maxLength())
                issues.add(issue("KEYWORD_ARGUMENT_TOO_LONG", field + ".data[" + position + "]", "Valeur trop longue pour " + argument.name()));
            if (!argument.allowedValues().isEmpty() && !argument.allowedValues().contains(value))
                issues.add(issue("KEYWORD_ARGUMENT_VALUE_INVALID", field + ".data[" + position + "]", "Valeur non autorisée pour " + argument.name()));
        }
    }

    private static TestSpecificationIssue issue(String code, String field, String message) { return new TestSpecificationIssue(code, field, message, true); }
    private static String legacyMappingIssueCode(String code) {
        return switch (code) {
            case "CAPABILITY_MISSING" -> "CAPABILITY_NOT_CERTIFIED";
            case "AMBIGUOUS" -> "MAPPING_AMBIGUOUS";
            case "ARGUMENT_INVALID" -> "MAPPING_ARGUMENT_INVALID";
            default -> code;
        };
    }
    private static boolean blank(String value) { return value == null || value.trim().isEmpty(); }
    private static TestSpecificationResponse.KeywordCandidateResponse toResponse(ProjectRobotKeyword keyword, long version) {
        return new TestSpecificationResponse.KeywordCandidateResponse(keyword.name(), keyword.arguments().stream()
                .map(argument -> new TestSpecificationResponse.Argument(argument.name(), argument.type(), argument.required(), argument.maxLength(), argument.allowedValues())).toList(), version);
    }
}
