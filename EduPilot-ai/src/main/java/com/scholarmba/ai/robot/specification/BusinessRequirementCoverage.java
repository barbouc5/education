package com.scholarmba.ai.robot.specification;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Bounded comparison with the original request, never a source of repaired model output. */
final class BusinessRequirementCoverage {
    private static final Pattern VERIFICATION = Pattern.compile("(?iu)\\b(?:vérifier|verifier|contrôler|controler|confirmer)\\b");
    private static final Pattern TITLE_VERIFICATION = Pattern.compile("(?iu)\\b(?:vérifier|verifier|contrôler|controler|confirmer)\\b[^.;\\r\\n]{0,160}\\btitre\\b");
    private static final Pattern TITLE = Pattern.compile("(?iu)\\btitre\\b");
    private static final Pattern EXPECTED_TITLE = Pattern.compile(
            "(?iu)\\btitre(?:\\s+de\\s+(?:la\\s+)?page)?\\s+(?:est|soit|vaut|doit\\s+[êe]tre|correspond\\s+[àa])\\s+"
                    + "(?:«([^»]+)»|\"([^\"]+)\"|'([^']+)'|([^.;\\r\\n]+))");
    private static final Pattern VISIBLE_TITLE = Pattern.compile(
            "(?iu)\\btitre(?:\\s+de\\s+(?:la\\s+)?page)?\\s+(.+?)\\s+(?:est|soit|doit\\s+[êe]tre)\\s+(?:visible|affiché|affiche|présent|present)\\b");
    private static final Pattern NAVIGATION = Pattern.compile("\\b(?:ouvrir|aller|naviguer|acceder)\\b");
    private static final Pattern PAGE_TARGET = Pattern.compile(
            "(?iu)\\b(?:ouvrir|naviguer vers|accéder à|acceder a|aller sur)\\s+(?:la\\s+)?page\\s+(?:des|de|du|d['’])\\s*([^,.;\\r\\n]+)");

    private BusinessRequirementCoverage() { }

    static List<TestSpecificationIssue> check(BusinessTestUnderstanding understanding, String request) {
        if (request == null || understanding == null || !VERIFICATION.matcher(request).find() || !TITLE.matcher(request).find())
            return List.of();
        if (!TITLE_VERIFICATION.matcher(request).find()) return notEvaluated();
        String qualifiers = request.replaceAll("«[^»]*»|\"[^\"]*\"", "").toLowerCase(Locale.ROOT);
        String normalized = normalize(qualifiers);
        // Negation, alternatives, conditions and multiple page contexts exceed this rule's proof boundary.
        if (Pattern.compile("(?iu)\\b(?:ou|sinon)\\b").matcher(qualifiers).find())
            return List.of(issue("BUSINESS_REQUIREMENT_AMBIGUOUS", "La vérification du titre présente plusieurs interprétations.", true));
        if (normalized.matches(".*\\b(?:pas|jamais|si|sauf)\\b.*")) return notEvaluated();
        List<String> expected = titles(request);
        if (expected.size() != 1) return notEvaluated();
        String value = expected.getFirst();
        if (normalize(value).matches("(?:visible|affiche|present|renseigne|non vide|correct|conforme)")) return notEvaluated();
        var targetMatcher = PAGE_TARGET.matcher(request);
        String target = targetMatcher.find() ? normalize(beforeNextAction(targetMatcher.group(1))) : null;
        if (targetMatcher.find()) return notEvaluated();

        List<TestSpecificationIssue> issues = new ArrayList<>();
        if (target != null && !target.isBlank() && understanding.steps().stream().noneMatch(step ->
                NAVIGATION.matcher(normalize(step.action())).find()
                        && containsPhrase(normalize(step.action() + " " + String.join(" ", step.data())), target)))
            issues.add(issue("BUSINESS_REQUIREMENT_OMITTED", "La navigation vers la page explicitement demandée n'est pas conservée.", true));
        boolean titlePreserved = understanding.steps().stream().anyMatch(step -> {
            if (step.action() == null || !VERIFICATION.matcher(step.action()).find() || !TITLE.matcher(step.action()).find()) return false;
            List<String> assertions = new ArrayList<>();
            assertions.add(step.assertion() == null ? "" : step.assertion());
            assertions.addAll(understanding.assertions());
            return assertions.stream().anyMatch(assertion -> !normalize(assertion).matches(".*\\b(?:pas|jamais)\\b.*")
                    && (assertion.trim().equals(value) || titles(assertion).contains(value)));
        });
        if (!titlePreserved)
            issues.add(issue("BUSINESS_REQUIREMENT_OMITTED", "La vérification explicite du titre et de sa valeur attendue n'est pas conservée.", true));
        return List.copyOf(issues);
    }

    private static List<String> titles(String text) {
        List<String> values = new ArrayList<>();
        var visible = VISIBLE_TITLE.matcher(text);
        while (visible.find()) values.add(clean(visible.group(1)));
        if (!values.isEmpty()) return values.stream().distinct().toList();
        var matcher = EXPECTED_TITLE.matcher(text);
        while (matcher.find()) {
            for (int group = 1; group <= 4; group++) if (matcher.group(group) != null) {
                String value = group == 4 ? beforeNextAction(matcher.group(group)) : matcher.group(group);
                values.add(clean(value));
                break;
            }
        }
        return values.stream().distinct().toList();
    }

    private static String beforeNextAction(String value) {
        return value.split("(?iu)\\s+(?:et|puis)\\s+(?=(?:vérifier|verifier|contrôler|controler|ouvrir|confirmer)\\b)", 2)[0].trim();
    }
    private static String clean(String value) { return value.trim().replaceAll("^[«\"']+|[»\"']+$", "").trim(); }
    private static boolean containsPhrase(String value, String phrase) { return (" " + value + " ").contains(" " + phrase + " "); }
    private static String normalize(String value) {
        return Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }
    private static List<TestSpecificationIssue> notEvaluated() {
        return List.of(issue("BUSINESS_REQUIREMENT_COVERAGE_NOT_EVALUATED", "La règle bornée ne permet pas d'établir la couverture de cette vérification du titre.", false));
    }
    private static TestSpecificationIssue issue(String code, String message, boolean blocking) {
        return new TestSpecificationIssue(code, "businessRequest", message, blocking);
    }
}
