package com.scholarmba.ai.robot.specification;

import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeyword;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeywordArgument;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RobotCapabilityRegistryTest {
    private final RobotCapabilityRegistry registry = new RobotCapabilityRegistry();

    @Test
    void exposesOnlyTheThreeClosedServerOwnedBindings() {
        assertThat(registry.binding(BusinessCapabilityType.NAVIGATION)).get()
                .extracting(RobotCapabilityRegistry.Binding::keywordName)
                .isEqualTo("Aller a la page EduPilot");
        assertThat(registry.binding(BusinessCapabilityType.PAGE_TITLE_VERIFICATION)).get()
                .extracting(RobotCapabilityRegistry.Binding::keywordName)
                .isEqualTo("Verifier le titre de page");
        assertThat(registry.binding(BusinessCapabilityType.SHELL_VERIFICATION)).get()
                .extracting(RobotCapabilityRegistry.Binding::keywordName)
                .isEqualTo("Verifier le shell EduPilot");
        assertThat(registry.binding(BusinessCapabilityType.UNSUPPORTED)).isEmpty();
        assertThat(RobotCapabilityRegistry.REGISTRY_VERSION).isEqualTo("6.3.3");
    }

    @Test
    void rejectsCatalogKeywordWhoseSignatureDiffersFromRegistry() {
        RobotCapabilityRegistry.Binding binding = registry.binding(BusinessCapabilityType.NAVIGATION).orElseThrow();
        ProjectRobotKeyword incompatible = keyword("Aller a la page EduPilot",
                new ProjectRobotKeywordArgument(UUID.randomUUID(), 0, "route", "TEXT", 120, true,
                        List.of()));

        assertThat(registry.validateSignature(binding, incompatible))
                .contains("signature Robot incompatible");
    }

    @Test
    void rejectsValueOutsideCertifiedRouteAllowList() {
        RobotCapabilityRegistry.Binding binding = registry.binding(BusinessCapabilityType.NAVIGATION).orElseThrow();
        ProjectRobotKeyword keyword = keyword("Aller a la page EduPilot",
                new ProjectRobotKeywordArgument(UUID.randomUUID(), 0, "path", "ROUTE", 32, true,
                        List.of("/eleves")));

        assertThat(registry.validateSignature(binding, keyword)).isNull();
        assertThat(registry.validateValues(binding, keyword, List.of("/administration")))
                .isEqualTo("argument Robot invalide");
    }

    @Test
    void neverUsesACandidateKeywordNameSuppliedOutsideTheRegistry() {
        RobotCapabilityRegistry.Binding binding = registry.binding(BusinessCapabilityType.NAVIGATION).orElseThrow();
        ProjectRobotKeyword invented = keyword("Mot-cle propose par le LLM",
                new ProjectRobotKeywordArgument(UUID.randomUUID(), 0, "path", "ROUTE", 32, true,
                        List.of("/eleves")));

        assertThat(registry.validateSignature(binding, invented))
                .contains("binding Robot incompatible");
    }

    private static ProjectRobotKeyword keyword(String name, ProjectRobotKeywordArgument argument) {
        return new ProjectRobotKeyword(UUID.randomUUID(), UUID.randomUUID(), name,
                name.toLowerCase().replace(" ", ""), null, 0, List.of(argument));
    }
}
