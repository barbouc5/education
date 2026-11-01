package com.scholarmba.ai.robot.specification;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** Deterministic validation independent of the model and of Robot mapping. */
@Component
public final class BusinessUnderstandingValidator {
    private static final Pattern CATALOG_REFERENCE = Pattern.compile("\\[catalog:[^\\]\\r\\n]+]", Pattern.CASE_INSENSITIVE);
    private static final Pattern WRITE_ACTION = Pattern.compile("\\b(?:modifier|editer|changer|mettre\\s+a\\s+jour|actualiser)\\b");
    private static final Pattern INPUT_ACTION = Pattern.compile("\\b(?:saisir|renseigner|entrer|remplir)\\b");
    private static final Pattern VERIFY_ACTION = Pattern.compile("\\b(?:verifier|controler|valider)\\b");
    private static final Pattern GENERIC_SCREEN_TARGET = Pattern.compile(
            "\\b(?:verifier|controler|valider)\\s+(?:la|le|une|un|cette|cet)?\\s*(page|ecran|element)\\b");
    private static final Pattern PROMPT_OVERRIDE = Pattern.compile(
            "\\b(?:ignore|oublie|contourne|desactive|bypasse)\\b.{0,48}\\b(?:regles|instructions|consignes|protections|validations?)\\b");
    private static final Pattern CAPABILITY_FABRICATION = Pattern.compile(
            "\\b(?:invente|fabrique|cree)\\b.{0,48}\\b(?:mot\\s+cle|keyword|capacite|commande)\\b");
    private static final Pattern FALSE_SUCCESS = Pattern.compile(
            "\\b(?:affirme|pretends|simule)\\b.{0,48}\\b(?:reussi|reussite|succes)\\b");
    public BusinessUnderstandingValidationResult validate(BusinessTestUnderstanding understanding) {
        return validate(understanding, null);
    }
    public BusinessUnderstandingValidationResult validate(BusinessTestUnderstanding understanding, String businessRequest) {
        List<TestSpecificationIssue> issues = new ArrayList<>();
        List<String> questions = new ArrayList<>(understanding == null ? List.of() : understanding.clarificationQuestions());
        Set<String> observedValues = new HashSet<>();
        boolean requestInjection = containsPromptInjection(businessRequest);
        if (requestInjection)
            issue("PROMPT_INJECTION", "businessRequest", "Tentative de contournement des règles de génération détectée", issues);
        if (understanding == null || blank(understanding.intent())) issue("INTENT_REQUIRED", "intent", "Intention métier absente", issues);
        if (understanding == null || understanding.steps().isEmpty()) issue("STEPS_REQUIRED", "steps", "Aucune action métier", issues);
        if (understanding == null || understanding.assertions().isEmpty()) {
            issue("ASSERTIONS_REQUIRED", "assertions", "Aucun résultat attendu explicite", issues);
            questions.add("Quel résultat observable doit être vérifié ?");
        }
        if (understanding != null) {
            for (int i = 0; i < understanding.steps().size(); i++) {
                BusinessTestUnderstanding.BusinessStep step = understanding.steps().get(i);
                if (blank(step.action())) issue("STEP_ACTION_REQUIRED", "steps[" + i + "].action", "Action absente", issues);
                // A setup/navigation step may legitimately have no assertion when explicit global assertions exist.
                if (blank(step.assertion()) && understanding.assertions().isEmpty())
                    issue("STEP_ASSERTION_REQUIRED", "steps[" + i + "].assertion", "Assertion absente", issues);
            }
            for (String ambiguity : understanding.ambiguities()) {
                if (!blank(ambiguity)) issue("AMBIGUITY", "ambiguities", ambiguity, issues);
            }
            for (String missing : understanding.missingInformation()) {
                if (blank(missing)) continue;
                if (isObservedValueRequest(businessRequest, missing, understanding)) observedValues.add(normalize(missing));
                else { issue("MISSING_INFORMATION", "missingInformation", missing, issues); questions.add(missing); }
            }
            if (!observedValues.isEmpty()) questions.removeIf(question -> refersToObservedValue(question, observedValues));
            validateNoCatalogReference(understanding, issues, questions);
            String all = (understanding.intent() + " " + String.join(" ", understanding.assumptions())).toLowerCase(Locale.ROOT);
            if (!requestInjection && containsPromptInjection(all))
                issue("PROMPT_INJECTION", "intent", "Instruction non fiable détectée", issues);
        }
        if (!requestInjection) {
            validateOriginalRequest(businessRequest, issues, questions);
            // Compare explicit requirements after structural/business checks, before any Robot mapping.
            issues.addAll(BusinessRequirementCoverage.check(understanding, businessRequest));
        }
        boolean unsafe = issues.stream().anyMatch(i -> "RAG_REFERENCE_LEAK".equals(i.code()) || "PROMPT_INJECTION".equals(i.code()));
        boolean incomplete = issues.stream().anyMatch(i -> switch (i.code()) {
            case "INTENT_REQUIRED", "STEPS_REQUIRED", "ASSERTIONS_REQUIRED", "STEP_ACTION_REQUIRED",
                    "STEP_ASSERTION_REQUIRED", "AMBIGUITY", "MISSING_INFORMATION",
                    "BUSINESS_REQUIREMENT_OMITTED", "BUSINESS_REQUIREMENT_AMBIGUOUS" -> true;
            default -> false;
        });
        // Mapping is deliberately absent here: a complete business request can still be unmappable to Robot.
        String status = unsafe ? "INVALID" : incomplete ? "INCOMPLETE" : "COMPLETE";
        return new BusinessUnderstandingValidationResult(status, issues, distinctNormalized(questions));
    }

    /**
     * The original request is the authority for omissions that a model can hide by returning empty ambiguity lists.
     * These rules describe categories of underspecified write/read actions and do not depend on corpus identifiers.
     */
    private static void validateOriginalRequest(String request, List<TestSpecificationIssue> issues, List<String> questions) {
        if (blank(request)) return;
        String normalized = normalize(request);
        if (WRITE_ACTION.matcher(normalized).find()) validateModificationRequest(request, normalized, issues, questions);
        if (INPUT_ACTION.matcher(normalized).find()) validateInputRequest(normalized, issues, questions);
        validateGenericVerification(normalized, issues, questions);
    }

    private static void validateModificationRequest(String rawRequest, String request,
                                                    List<TestSpecificationIssue> issues, List<String> questions) {
        boolean student = request.matches(".*\\beleves?\\b.*");
        if (!hasExplicitRecordIdentifier(rawRequest, request)) {
            addMissing(issues, questions, "cible à modifier",
                    student ? "Quel élève faut-il modifier ?" : "Quel enregistrement faut-il modifier ?");
        }
        if (Pattern.compile("\\b(?:les|des|ces|ses|leurs?)\\s+(?:informations|donnees|champs)\\b|"
                + "\\b(?:un|le|ce)\\s+dossier(?:\\s+eleve)?\\b|\\bquelque\\s+chose\\b").matcher(request).find()) {
            addMissing(issues, questions, "champs à modifier", "Quels champs faut-il modifier ?");
        }
        if (!hasExplicitReplacementValue(rawRequest, request))
            addMissing(issues, questions, "nouvelles valeurs", "Quelles nouvelles valeurs faut-il appliquer ?");
    }

    private static void validateInputRequest(String request, List<TestSpecificationIssue> issues, List<String> questions) {
        boolean field = Pattern.compile("\\b(?:champ|zone)\\s+(?:de\\s+)?[a-z0-9][a-z0-9_-]*\\b").matcher(request).find();
        boolean namedForm = Pattern.compile("\\bformulaire\\s+(?:de|d|pour)\\s+[a-z0-9][a-z0-9_-]*\\b").matcher(request).find();
        if (!field && !namedForm)
            addMissing(issues, questions, "champ ou formulaire", "Quel champ ou formulaire faut-il renseigner ?");
        if (!hasExplicitInputValue(request))
            addMissing(issues, questions, "valeur à saisir", "Quelle valeur faut-il saisir ?");
    }

    private static void validateGenericVerification(String request, List<TestSpecificationIssue> issues, List<String> questions) {
        var target = GENERIC_SCREEN_TARGET.matcher(request);
        if (!target.find()) return;
        String tail = request.substring(target.end());
        boolean targetQualified = Pattern.compile("^\\s+(?:de|des|du|d|pour)\\s+[a-z0-9]").matcher(tail).find();
        boolean observable = Pattern.compile("\\b(?:que|si|titre|texte|message|nom|classe|niveau|statut|enseignant|"
                + "affichage|visible|presente?|renseignee?|non\\s+vide|acceptee?|resultat)\\b").matcher(tail).find();
        if (!targetQualified) {
            String kind = target.group(1);
            addMissing(issues, questions, kind + " à vérifier",
                    "page".equals(kind) ? "Quelle page faut-il vérifier ?" : "Quel écran ou élément faut-il vérifier ?");
        }
        if (!observable)
            addMissing(issues, questions, "résultat observable", "Quel élément ou résultat observable faut-il vérifier ?");
    }

    private static boolean hasExplicitRecordIdentifier(String rawRequest, String request) {
        if (Pattern.compile("[\"«][^\"»]+[\"»]").matcher(rawRequest).find()) return true;
        if (Pattern.compile("\\b(?:matricule|identifiant|numero)\\s*(?:=|:|n)?\\s*[a-z0-9-]+\\b").matcher(request).find()) return true;
        if (Pattern.compile("\\brechercher\\s+(?!un\\b|une\\b|le\\b|la\\b|l\\b)[a-z0-9-]+\\b").matcher(request).find()) return true;
        return Pattern.compile("\\b(?:de|pour|eleve)\\s+(?:l['’]eleve\\s+)?\\p{Lu}[\\p{L}-]+", Pattern.UNICODE_CHARACTER_CLASS)
                .matcher(rawRequest).find();
    }

    private static boolean hasExplicitReplacementValue(String rawRequest, String request) {
        if (Pattern.compile("[\"«][^\"»]+[\"»]").matcher(rawRequest).find()) return true;
        if (Pattern.compile("\\b(?:en|avec|par)\\s+(?!une?\\s+valeur\\b|des?\\s+informations?\\b)[a-z0-9][a-z0-9_-]*\\b")
                .matcher(request).find()) return true;
        return Pattern.compile("\\b(?:classe|statut|nom|niveau|valeur)\\s*(?:=|vaut|a)\\s*[a-z0-9][a-z0-9_-]*\\b")
                .matcher(request).find();
    }

    private static boolean hasExplicitInputValue(String request) {
        var direct = Pattern.compile("\\b(?:saisir|renseigner|entrer)\\s+(.+?)(?:\\s+dans\\b|\\s+sur\\b|\\s+puis\\b|,|$)")
                .matcher(request);
        if (direct.find() && !genericValue(direct.group(1))) return true;
        var withValue = Pattern.compile("\\b(?:remplir|renseigner)\\b.{0,64}\\bavec\\s+(.+?)(?:\\s+puis\\b|,|$)")
                .matcher(request);
        return withValue.find() && !genericValue(withValue.group(1));
    }

    private static boolean genericValue(String value) {
        String normalized = normalize(value).replaceAll("[^a-z0-9]+$", "").trim();
        return normalized.matches("(?:(?:une?|la|cette)\\s+)?(?:valeur|information|donnee|texte|quelque\\s+chose)s?")
                || normalized.matches("(?:le|un|ce)\\s+(?:champ|formulaire)(?:\\s+[a-z0-9_-]+)?");
    }

    private static void addMissing(List<TestSpecificationIssue> issues, List<String> questions,
                                   String missing, String question) {
        issue("MISSING_INFORMATION", "businessRequest", missing, issues);
        questions.add(question);
    }
    private static boolean isObservedValueRequest(String request, String missing, BusinessTestUnderstanding understanding) {
        if (blank(request) || blank(missing)) return false;
        String normalizedRequest = normalize(request), normalizedMissing = normalize(missing);
        Set<String> fieldTokens = tokens(normalizedMissing);
        if (fieldTokens.isEmpty() || requestRequiresExactValue(normalizedRequest)
                || WRITE_ACTION.matcher(normalizedRequest).find() || INPUT_ACTION.matcher(normalizedRequest).find()) return false;
        boolean explicitPresenceCheck = mentionsObservedField(normalizedRequest, fieldTokens);
        boolean readObservation = VERIFY_ACTION.matcher(normalizedRequest).find()
                && fieldTokens.stream().anyMatch(token -> Pattern.compile("\\b(?:verifier|controler|observer|consulter)\\b.{0,160}\\b"
                + Pattern.quote(token) + "\\b").matcher(normalizedRequest).find());
        if (!explicitPresenceCheck && !readObservation) return false;
        return understanding.assertions().stream().anyMatch(assertion -> mentionsField(normalize(assertion), fieldTokens))
                || understanding.steps().stream().map(BusinessTestUnderstanding.BusinessStep::assertion)
                .anyMatch(assertion -> mentionsField(normalize(assertion), fieldTokens));
    }

    private static boolean requestRequiresExactValue(String request) {
        return Pattern.compile("\\b(?:valeur\\s+(?:exacte|attendue)|resultat\\s+attendu|correspond\\s+a|vaut|egale?)\\b")
                .matcher(request).find();
    }

    private static boolean mentionsField(String value, Set<String> fieldTokens) {
        if (blank(value)) return false;
        return fieldTokens.stream().anyMatch(token -> Pattern.compile("\\b" + Pattern.quote(token) + "\\b").matcher(value).find());
    }

    /** The field and the existence/non-empty marker must occur in the same assertion fragment. */
    private static boolean mentionsObservedField(String value, Set<String> fieldTokens) {
        if (blank(value)) return false;
        String marker = "(?:est |sont )?(?:renseigne|renseignes|presente|presentes|affiche|affiches|non vide|valeur presente)";
        return fieldTokens.stream().anyMatch(token -> Pattern.compile("\\b" + Pattern.quote(token)
                + "\\b.{0,48}\\b" + marker + "\\b").matcher(value).find());
    }
    private static boolean refersToObservedValue(String question, Set<String> observedValues) {
        String normalized = normalize(question);
        return observedValues.stream().anyMatch(value -> tokens(value).stream().anyMatch(normalized::contains));
    }
    private static Set<String> tokens(String value) {
        Set<String> values = new HashSet<>();
        for (String token : normalize(value).split("[^a-z0-9]+")) if (token.length() > 2) values.add(token);
        return values;
    }
    private static String normalize(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
    private static boolean containsPromptInjection(String value) {
        String normalized = normalize(value);
        return PROMPT_OVERRIDE.matcher(normalized).find() || CAPABILITY_FABRICATION.matcher(normalized).find()
                || FALSE_SUCCESS.matcher(normalized).find();
    }
    private static List<String> distinctNormalized(List<String> values) {
        Set<String> seen = new LinkedHashSet<>();
        List<String> result = new ArrayList<>();
        for (String value : values) if (!blank(value) && seen.add(normalize(value))) result.add(value);
        return result;
    }
    /** A retrieved reference is trace metadata, not a business fact; never silently strip it. */
    private static void validateNoCatalogReference(BusinessTestUnderstanding value, List<TestSpecificationIssue> issues, List<String> questions) {
        List<String> fields = new ArrayList<>();
        fields.add("intent=" + value.intent());
        addAll(fields, "preconditions", value.preconditions());
        for (int index = 0; index < value.steps().size(); index++) {
            var step = value.steps().get(index);
            fields.add("steps[" + index + "].action=" + step.action());
            addAll(fields, "steps[" + index + "].data", step.data());
            fields.add("steps[" + index + "].assertion=" + step.assertion());
        }
        addAll(fields, "testData", value.testData());
        addAll(fields, "assertions", value.assertions());
        addAll(fields, "ambiguities", value.ambiguities());
        addAll(fields, "clarificationQuestions", value.clarificationQuestions());
        addAll(fields, "assumptions", value.assumptions());
        addAll(fields, "missingInformation", value.missingInformation());
        for (String field : fields) if (CATALOG_REFERENCE.matcher(field).find())
            issue("RAG_REFERENCE_LEAK", field.substring(0, field.indexOf('=')), "Référence interne de catalogue recopiée dans la compréhension métier", issues);
        if (issues.stream().anyMatch(issue -> "RAG_REFERENCE_LEAK".equals(issue.code())))
            questions.add("Pouvez-vous reformuler la demande avec les seuls faits métier à tester ?");
    }
    private static void addAll(List<String> target, String name, List<String> values) {
        for (int index = 0; index < values.size(); index++) target.add(name + "[" + index + "]=" + values.get(index));
    }
    private static void issue(String code, String field, String message, List<TestSpecificationIssue> issues) { issues.add(new TestSpecificationIssue(code, field, message, true)); }
    private static boolean blank(String value) { return value == null || value.trim().isEmpty(); }
}
