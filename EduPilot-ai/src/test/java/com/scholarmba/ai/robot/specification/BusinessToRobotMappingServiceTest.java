package com.scholarmba.ai.robot.specification;

import com.scholarmba.ai.robot.RobotTestFixtures;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BusinessToRobotMappingServiceTest {
    private final BusinessToRobotMappingService service = new BusinessToRobotMappingService();

    @Test void mapsFrenchNavigationSynonymsWithoutExposingRobotKeywordToUnderstanding() {
        var result = service.map(understanding("Accéder aux élèves", List.of("liste des élèves"), "page affichée"), RobotTestFixtures.catalogSnapshot());
        assertThat(result.status()).isEqualTo("MAPPED");
        assertThat(result.mappings()).containsExactly("steps[0] -> Aller a la page EduPilot");
        assertThat(result.resolvedSteps().getFirst().data()).containsExactly("/eleves");
        assertThat(result.ruleIds()).containsExactly("SEMANTIC_NAVIGATION_V1");
        assertThat(BusinessToRobotMappingService.RULESET_VERSION).isEqualTo("6.1.3");
    }

    @Test void mapsPageTitleWithBusinessDataAndCertifiedSignature() {
        var result = service.map(understanding("Contrôler le titre", List.of("Gestion des élèves"), "titre visible"), RobotTestFixtures.catalogSnapshot());
        assertThat(result.status()).isEqualTo("MAPPED");
        assertThat(result.resolvedSteps().getFirst().keywordName()).isEqualTo("Verifier le titre de page");
        assertThat(result.resolvedSteps().getFirst().data()).containsExactly("Gestion des élèves");
    }

    @Test void rejectsUncertifiedBusinessCapabilityInsteadOfInventingKeyword() {
        var result = service.map(understanding("Rechercher un élève", List.of("Dupont"), "résultat visible"), RobotTestFixtures.catalogSnapshot());
        assertThat(result.status()).isEqualTo("CAPABILITY_NOT_CERTIFIED");
        assertThat(result.blockerCodes()).containsExactly("CAPABILITY_NOT_CERTIFIED");
        assertThat(result.mappings()).isEmpty();
    }

    @Test void rejectsAmbiguousMultiActionInsteadOfSelectingOneKeywordArbitrarily() {
        var result = service.map(understanding("Ouvrir le dashboard puis vérifier le titre", List.of("Gestion"), "titre visible"), RobotTestFixtures.catalogSnapshot());
        assertThat(result.status()).isEqualTo("MAPPING_AMBIGUOUS");
        assertThat(result.blockerCodes()).containsExactly("MAPPING_AMBIGUOUS");
    }

    @Test void validatesArgumentsAfterSemanticResolution() {
        var catalog = RobotTestFixtures.catalogSnapshot();
        var result = service.map(understanding("Vérifier le titre", List.of("x".repeat(121)), "titre visible"), catalog);
        assertThat(result.status()).isEqualTo("MAPPING_ARGUMENT_INVALID");
    }

    private static BusinessTestUnderstanding understanding(String action, List<String> data, String assertion) {
        return new BusinessTestUnderstanding("Demande métier", List.of(),
                List.of(new BusinessTestUnderstanding.BusinessStep(action, data, assertion)), List.of(), List.of(assertion),
                List.of(), List.of(), List.of(), List.of());
    }
}
