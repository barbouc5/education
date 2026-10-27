package com.scholarmba.ai.robot.specification;

import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeyword;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeywordArgument;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Closed, server-owned registry of business capabilities and their exact Robot bindings.
 * No value supplied by the LLM, RAG context or an API client can add or replace a binding.
 */
@Component
public class RobotCapabilityRegistry {
    public static final String REGISTRY_VERSION = "6.3.3";

    private final Map<BusinessCapabilityType, Binding> bindings = Map.of(
            BusinessCapabilityType.NAVIGATION,
            new Binding(BusinessCapabilityType.NAVIGATION, "Ouvrir une page",
                    "Naviguer vers une route autorisée par le catalogue du projet.",
                    "STRUCTURED_NAVIGATION_V1", "Aller a la page EduPilot",
                    List.of(new ExpectedArgument("path", "route", "ROUTE", true, 32, ValuePolicy.CATALOG_ALLOWED_VALUE))),
            BusinessCapabilityType.PAGE_TITLE_VERIFICATION,
            new Binding(BusinessCapabilityType.PAGE_TITLE_VERIFICATION, "Vérifier le titre de la page",
                    "Vérifier un titre attendu affiché par la page.",
                    "STRUCTURED_PAGE_TITLE_V1", "Verifier le titre de page",
                    List.of(new ExpectedArgument("title", "expectedTitle", "TEXT", true, 120, ValuePolicy.NON_BLANK_TEXT))),
            BusinessCapabilityType.SHELL_VERIFICATION,
            new Binding(BusinessCapabilityType.SHELL_VERIFICATION, "Vérifier le shell EduPilot",
                    "Vérifier la présence du shell EduPilot.",
                    "STRUCTURED_SHELL_V1", "Verifier le shell EduPilot", List.of())
    );

    public Optional<Binding> binding(BusinessCapabilityType type) {
        return Optional.ofNullable(bindings.get(type));
    }

    /** Public, Robot-independent capability metadata for project-scoped discovery. */
    public List<Binding> supportedBindings() {
        return List.of(bindings.get(BusinessCapabilityType.NAVIGATION),
                bindings.get(BusinessCapabilityType.PAGE_TITLE_VERIFICATION),
                bindings.get(BusinessCapabilityType.SHELL_VERIFICATION));
    }

    /** Returns a safe diagnostic when the catalog signature differs from the closed registry. */
    public String validateSignature(Binding binding, ProjectRobotKeyword keyword) {
        if (binding == null || keyword == null || !binding.keywordName().equals(keyword.name())) {
            return "binding Robot incompatible avec le registre " + REGISTRY_VERSION;
        }
        if (keyword.arguments().size() != binding.arguments().size()) {
            return "signature Robot incompatible avec le registre " + REGISTRY_VERSION;
        }
        for (int index = 0; index < binding.arguments().size(); index++) {
            ExpectedArgument expected = binding.arguments().get(index);
            ProjectRobotKeywordArgument actual = keyword.arguments().get(index);
            if (actual.position() != index || !expected.name().equals(actual.name())
                    || !expected.type().equals(actual.type()) || expected.required() != actual.required()
                    || expected.maxLength() != actual.maxLength()) {
                return "signature Robot incompatible avec le registre " + REGISTRY_VERSION;
            }
            if (expected.valuePolicy() == ValuePolicy.CATALOG_ALLOWED_VALUE && actual.allowedValues().isEmpty()) {
                return "valeurs autorisées absentes de la signature Robot";
            }
            if (expected.valuePolicy() == ValuePolicy.NON_BLANK_TEXT && !actual.allowedValues().isEmpty()) {
                return "valeurs autorisées inattendues pour un argument texte";
            }
        }
        return null;
    }

    public String validateValues(Binding binding, ProjectRobotKeyword keyword, List<String> values) {
        if (values == null || values.size() != binding.arguments().size()) {
            return "arité incompatible avec " + binding.keywordName();
        }
        for (int index = 0; index < values.size(); index++) {
            String value = values.get(index);
            ProjectRobotKeywordArgument actual = keyword.arguments().get(index);
            ExpectedArgument expected = binding.arguments().get(index);
            if (value == null || value.isBlank() || value.length() > actual.maxLength()) {
                return "argument Robot invalide";
            }
            if (expected.valuePolicy() == ValuePolicy.CATALOG_ALLOWED_VALUE
                    && !actual.allowedValues().contains(value)) {
                return "argument Robot invalide";
            }
        }
        return null;
    }

    public record Binding(BusinessCapabilityType type, String label, String description, String mappingRuleId,
                          String keywordName,
                          List<ExpectedArgument> arguments) {
        public Binding { arguments = arguments == null ? List.of() : List.copyOf(arguments); }

        public Binding(BusinessCapabilityType type, String keywordName, List<ExpectedArgument> arguments) {
            this(type, type.name(), "", type.name(), keywordName, arguments);
        }
    }

    public record ExpectedArgument(String name, String inputName, String type, boolean required, int maxLength,
                                   ValuePolicy valuePolicy) {
        public ExpectedArgument(String name, String type, boolean required, int maxLength, ValuePolicy valuePolicy) {
            this(name, name, type, required, maxLength, valuePolicy);
        }
    }

    public enum ValuePolicy {
        CATALOG_ALLOWED_VALUE,
        NON_BLANK_TEXT
    }
}
