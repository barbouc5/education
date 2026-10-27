package com.scholarmba.ai.robot.specification;

import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BusinessToRobotMappingServiceTest {
    private final BusinessToRobotMappingService service = new BusinessToRobotMappingService();

    @Test void mapsNavigationToStudentsWithRobotIndependentCapability() {
        var result = service.map(understanding("Accéder aux élèves", List.of(), "La page est affichée"),
                RobotTestFixtures.catalogSnapshot());

        assertThat(result.status()).isEqualTo("MAPPED");
        assertThat(result.mappings()).containsExactly("steps[0] -> Aller a la page EduPilot");
        assertThat(result.resolvedSteps().getFirst().data()).containsExactly("/eleves");
        assertThat(result.ruleIds()).containsExactly("SEMANTIC_NAVIGATION_V2");
        assertThat(result.diagnostics()).singleElement().satisfies(diagnostic -> {
            assertThat(diagnostic.status()).isEqualTo(RobotStepMappingDiagnostic.Status.MAPPED);
            assertThat(diagnostic.capability().type()).isEqualTo(BusinessCapabilityType.NAVIGATION);
            assertThat(diagnostic.capability().arguments()).containsExactly("/eleves");
        });
        assertThat(BusinessToRobotMappingService.RULESET_VERSION).isEqualTo("6.3.6-D6");
    }

    @Test void extractsExpectedPageTitleFromAssertionNotInputData() {
        var result = service.map(understanding("Contrôler le titre", List.of("élèves"),
                "Le titre Gestion des élèves est visible"), RobotTestFixtures.catalogSnapshot());

        assertThat(result.status()).isEqualTo("MAPPED");
        assertThat(result.resolvedSteps().getFirst().keywordName()).isEqualTo("Verifier le titre de page");
        assertThat(result.resolvedSteps().getFirst().data()).containsExactly("Gestion des élèves");
        assertThat(result.diagnostics().getFirst().capability().type())
                .isEqualTo(BusinessCapabilityType.PAGE_TITLE_VERIFICATION);
    }

    @Test void doesNotTurnInputDataIntoAnExpectedTitle() {
        var result = service.map(understanding("Contrôler le titre", List.of("Gestion des élèves"),
                "Le titre est visible"), RobotTestFixtures.catalogSnapshot());

        assertThat(result.status()).isEqualTo("ARGUMENT_INVALID");
        assertThat(result.resolvedSteps()).isEmpty();
        assertThat(result.diagnostics().getFirst().capability().arguments()).isEmpty();
    }

    @Test void mapsOnlyUnambiguousNavigationSynonyms() {
        for (String action : List.of("Ouvrir la page des élèves", "Naviguer vers la page des élèves",
                "Se rendre sur la page des élèves", "Consulter la page des élèves", "Afficher la page des élèves")) {
            assertThat(service.map(understanding(action, List.of(), "La page est visible"),
                    RobotTestFixtures.catalogSnapshot()).status()).as(action).isEqualTo("MAPPED");
        }

        var detailRead = service.map(understanding("Consulter le cours de français", List.of("français"),
                "Le niveau est renseigné"), RobotTestFixtures.catalogSnapshot());
        assertThat(detailRead.status()).isEqualTo("CAPABILITY_MISSING");
        assertThat(detailRead.resolvedSteps()).isEmpty();
    }

    @Test void doesNotDowngradeFormOrRecordOpeningToListNavigation() {
        for (String action : List.of("Ouvrir le formulaire élève", "Ouvrir la fiche élève",
                "Consulter le dossier de l'élève")) {
            var result = service.map(understanding(action, List.of(), "Le contenu est visible"),
                    RobotTestFixtures.catalogSnapshot());

            assertThat(result.status()).as(action).isEqualTo("CAPABILITY_MISSING");
            assertThat(result.resolvedSteps()).as(action).isEmpty();
        }
    }

    @Test void mapsShellVerificationWithoutArguments() {
        var result = service.map(understanding("Vérifier le shell", List.of(), "Le shell est visible"),
                RobotTestFixtures.catalogSnapshot());

        assertThat(result.status()).isEqualTo("MAPPED");
        assertThat(result.resolvedSteps().getFirst().keywordName()).isEqualTo("Verifier le shell EduPilot");
        assertThat(result.diagnostics().getFirst().capability().type())
                .isEqualTo(BusinessCapabilityType.SHELL_VERIFICATION);
    }

    @Test void mapsEduPilotInterfaceDisplayToCertifiedShellKeyword() {
        String assertion = "Vérifier que l'interface EduPilot est correctement affichée";
        var result = service.map(understanding("Vérifier que l'interface EduPilot est correctement affichée",
                List.of(), assertion), RobotTestFixtures.catalogSnapshot());

        assertThat(result.status()).isEqualTo("MAPPED");
        assertThat(result.resolvedSteps()).singleElement().satisfies(step -> {
            assertThat(step.capabilityType()).isEqualTo(BusinessCapabilityType.SHELL_VERIFICATION);
            assertThat(step.keywordName()).isEqualTo("Verifier le shell EduPilot");
            assertThat(step.data()).isEmpty();
            assertThat(step.ruleId()).isEqualTo("SEMANTIC_SHELL_V2");
            assertThat(step.assertionReferences()).containsExactly(
                    new BusinessAssertionReference(AssertionScope.STEP, 0),
                    new BusinessAssertionReference(AssertionScope.GLOBAL, 0));
        });
    }

    @Test void leavesOpeningApplicationUnmappedWithoutFollowingCertifiedNavigation() {
        var result = service.map(understanding("Ouvrir l'application EduPilot", List.of(), ""),
                RobotTestFixtures.catalogSnapshot());

        assertThat(result.status()).isEqualTo("CAPABILITY_MISSING");
        assertThat(result.resolvedSteps()).isEmpty();
        assertThat(result.diagnostics().getFirst().status())
                .isEqualTo(RobotStepMappingDiagnostic.Status.CAPABILITY_MISSING);
    }

    @Test void doesNotMapGenericOrAmbiguousInterfaceAssertionsToShell() {
        var generic = service.map(understanding("Vérifier que l'interface est affichée", List.of(),
                "L'interface est affichée"), RobotTestFixtures.catalogSnapshot());
        assertThat(generic.status()).isEqualTo("CAPABILITY_MISSING");

        var ambiguous = service.map(understanding("Vérifier le shell EduPilot et le titre",
                List.of(), "L'interface EduPilot est affichée"), RobotTestFixtures.catalogSnapshot());
        assertThat(ambiguous.status()).isEqualTo("AMBIGUOUS");
        assertThat(ambiguous.resolvedSteps()).isEmpty();
    }

    @Test void shellDisplayCapabilityMustExistInTheProvidedActiveProjectSnapshot() {
        var source = RobotTestFixtures.catalogSnapshot();
        var withoutShell = catalogWithKeywords(source, source.keywords().stream()
                .filter(keyword -> !keyword.name().equals("Verifier le shell EduPilot")).toList());
        var result = service.map(understanding("Vérifier que l'interface EduPilot est correctement affichée",
                List.of(), "L'interface EduPilot est affichée"), withoutShell);

        assertThat(result.status()).isEqualTo("CAPABILITY_MISSING");
        assertThat(result.resolvedSteps()).isEmpty();
        assertThat(result.diagnostics().getFirst().status())
                .isEqualTo(RobotStepMappingDiagnostic.Status.CAPABILITY_MISSING);
    }

    @Test void applicationOpeningCanBeCoveredByTheNextActiveNavigationWithoutDuplicateKeyword() {
        var result = service.map(new BusinessTestUnderstanding("Ouvrir EduPilot puis consulter les élèves",
                List.of(), List.of(
                new BusinessTestUnderstanding.BusinessStep("Ouvrir l'application EduPilot", List.of(), ""),
                new BusinessTestUnderstanding.BusinessStep("Accéder à la page des élèves", List.of(), "La page est visible")),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of()),
                RobotTestFixtures.catalogSnapshot());

        assertThat(result.status()).isEqualTo("MAPPED");
        assertThat(result.resolvedSteps()).extracting(BusinessToRobotMappingService.ResolvedStep::ruleId)
                .containsExactly("SEMANTIC_APP_OPEN_VIA_NAVIGATION_V1", "SEMANTIC_NAVIGATION_V2");
        assertThat(result.resolvedSteps()).extracting(BusinessToRobotMappingService.ResolvedStep::keywordName)
                .containsExactly("Aller a la page EduPilot", "Aller a la page EduPilot");
        assertThat(result.resolvedSteps()).extracting(BusinessToRobotMappingService.ResolvedStep::data)
                .containsExactly(List.of("/eleves"), List.of("/eleves"));
        assertThat(result.diagnostics().getFirst().message()).contains("navigation de l'étape métier suivante");
    }

    @Test void openingApplicationCoverageIsUnavailableWhenFollowingNavigationKeywordIsInactive() {
        var source = RobotTestFixtures.catalogSnapshot();
        var withoutNavigation = catalogWithKeywords(source, source.keywords().stream()
                .filter(keyword -> !keyword.name().equals("Aller a la page EduPilot")).toList());
        var result = service.map(new BusinessTestUnderstanding("Ouvrir et consulter les élèves", List.of(), List.of(
                new BusinessTestUnderstanding.BusinessStep("Ouvrir l'application EduPilot", List.of(), ""),
                new BusinessTestUnderstanding.BusinessStep("Accéder à la page des élèves", List.of(), "La page est visible")),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of()), withoutNavigation);

        assertThat(result.status()).isEqualTo("CAPABILITY_MISSING");
        assertThat(result.resolvedSteps()).isEmpty();
        assertThat(result.diagnostics()).extracting(RobotStepMappingDiagnostic::status)
                .containsOnly(RobotStepMappingDiagnostic.Status.CAPABILITY_MISSING);
    }

    @Test void reportsUnsupportedBusinessCapabilityWithoutInventingAKeyword() {
        var result = service.map(understanding("Rechercher un élève", List.of("Dupont"),
                "Le résultat est visible"), RobotTestFixtures.catalogSnapshot());

        assertThat(result.status()).isEqualTo("CAPABILITY_MISSING");
        assertThat(result.legacyStatus()).isEqualTo("CAPABILITY_NOT_CERTIFIED");
        assertThat(result.blockerCodes()).containsExactly("CAPABILITY_MISSING");
        assertThat(result.mappings()).isEmpty();
        assertThat(result.diagnostics()).singleElement().satisfies(diagnostic -> {
            assertThat(diagnostic.capability().type()).isEqualTo(BusinessCapabilityType.UNSUPPORTED);
            assertThat(diagnostic.keywordName()).isNull();
        });
    }

    @Test void reportsMissingSupportedCapabilityInProjectCatalog() {
        ProjectRobotCatalogSnapshot withoutTitle = catalogWithKeywords(RobotTestFixtures.catalogSnapshot(),
                RobotTestFixtures.catalogSnapshot().keywords().stream()
                        .filter(keyword -> !keyword.name().equals("Verifier le titre de page")).toList());

        var result = service.map(understanding("Vérifier le titre", List.of(),
                "Le titre Gestion des élèves est visible"), withoutTitle);

        assertThat(result.status()).isEqualTo("CAPABILITY_MISSING");
        assertThat(result.diagnostics().getFirst().capability().type())
                .isEqualTo(BusinessCapabilityType.PAGE_TITLE_VERIFICATION);
        assertThat(result.diagnostics().getFirst().keywordName()).isNull();
    }

    @Test void reportsMissingAndInvalidArgumentsPrecisely() {
        var missingRoute = service.map(understanding("Ouvrir la page", List.of(), "La page est visible"),
                RobotTestFixtures.catalogSnapshot());
        assertThat(missingRoute.status()).isEqualTo("ARGUMENT_INVALID");
        assertThat(missingRoute.blockerCodes()).containsExactly("ARGUMENT_INVALID");

        String longTitle = "x".repeat(121);
        var invalidTitle = service.map(understanding("Vérifier le titre", List.of(),
                "Le titre " + longTitle + " est visible"), RobotTestFixtures.catalogSnapshot());
        assertThat(invalidTitle.status()).isEqualTo("ARGUMENT_INVALID");
        assertThat(invalidTitle.diagnostics().getFirst().message()).contains("argument Robot invalide");
    }

    @Test void reportsAmbiguousMultiCapabilityStepInsteadOfChoosingArbitrarily() {
        var result = service.map(understanding("Ouvrir le dashboard puis vérifier le titre", List.of(),
                "Le titre Tableau de bord est visible"), RobotTestFixtures.catalogSnapshot());

        assertThat(result.status()).isEqualTo("AMBIGUOUS");
        assertThat(result.legacyStatus()).isEqualTo("MAPPING_AMBIGUOUS");
        assertThat(result.blockerCodes()).containsExactly("AMBIGUOUS");
        assertThat(result.resolvedSteps()).isEmpty();
    }

    @Test void doesNotEvaluateIncompleteOrInvalidUnderstanding() {
        for (String status : List.of("INCOMPLETE", "INVALID")) {
            var result = service.map(understanding("Ouvrir les élèves", List.of(), "La page est visible"),
                    RobotTestFixtures.catalogSnapshot(), status);

            assertThat(result.status()).as(status).isEqualTo("NOT_EVALUATED");
            assertThat(result.mappings()).isEmpty();
            assertThat(result.blockers()).isEmpty();
            assertThat(result.diagnostics()).singleElement()
                    .satisfies(value -> assertThat(value.status())
                            .isEqualTo(RobotStepMappingDiagnostic.Status.NOT_EVALUATED));
        }
    }

    @Test void usesOnlyTheProvidedProjectSnapshotAndKeepsNoCrossProjectState() {
        var first = service.map(understanding("Ouvrir les élèves", List.of(), "La page est visible"),
                RobotTestFixtures.catalogSnapshot());
        var source = RobotTestFixtures.catalogSnapshot();
        UUID otherProjectId = UUID.randomUUID();
        var otherProfile = new ProjectRobotProfile(otherProjectId, source.profile().catalogVersion(),
                source.profile().testSetupKeyword(), source.profile().testTeardownKeyword(),
                source.profile().catalogConfigured(), source.profile().resourcesConfigured());
        var otherProjectCatalog = new ProjectRobotCatalogSnapshot(otherProjectId, 7L, otherProfile,
                source.resources(), source.keywords().stream()
                .filter(keyword -> !keyword.name().equals("Aller a la page EduPilot")).toList());

        var second = service.map(understanding("Ouvrir les élèves", List.of(), "La page est visible"),
                otherProjectCatalog);

        assertThat(first.status()).isEqualTo("MAPPED");
        assertThat(second.status()).isEqualTo("CAPABILITY_MISSING");
        assertThat(second.catalogVersion()).isEqualTo(7L);
        assertThat(second.resolvedSteps()).isEmpty();
    }

    @Test void rejectsDuplicateCatalogBindingsAsAmbiguous() {
        var source = RobotTestFixtures.catalogSnapshot();
        var keywords = new ArrayList<>(source.keywords());
        keywords.add(source.keywords().stream()
                .filter(keyword -> keyword.name().equals("Aller a la page EduPilot")).findFirst().orElseThrow());

        var result = service.map(understanding("Ouvrir les élèves", List.of(), "La page est visible"),
                catalogWithKeywords(source, keywords));

        assertThat(result.status()).isEqualTo("AMBIGUOUS");
        assertThat(result.resolvedSteps()).isEmpty();
    }

    private static ProjectRobotCatalogSnapshot catalogWithKeywords(ProjectRobotCatalogSnapshot source,
                                                                     List<com.scholarmba.ai.robot.catalog.project.ProjectRobotKeyword> keywords) {
        return new ProjectRobotCatalogSnapshot(source.projectId(), source.configurationVersion(), source.profile(),
                source.resources(), keywords);
    }

    private static BusinessTestUnderstanding understanding(String action, List<String> data, String assertion) {
        return new BusinessTestUnderstanding("Demande métier", List.of(),
                List.of(new BusinessTestUnderstanding.BusinessStep(action, data, assertion)), List.of(), List.of(assertion),
                List.of(), List.of(), List.of(), List.of());
    }
}
