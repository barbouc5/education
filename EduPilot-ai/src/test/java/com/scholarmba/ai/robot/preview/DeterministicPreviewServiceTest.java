package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.catalog.certification.CertificationRepository;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import com.scholarmba.ai.robot.specification.DeterministicRobotPlanAssembler;
import com.scholarmba.ai.robot.specification.DeterministicScenarioMappingService;
import com.scholarmba.ai.robot.specification.RobotCapabilityRegistry;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DeterministicPreviewServiceTest {
    final RobotPlanPreviewService authorization = mock(RobotPlanPreviewService.class);
    final PreviewValidationService validation = mock(PreviewValidationService.class);
    final CertificationRepository certifications = mock(CertificationRepository.class);
    final DeterministicPreviewRepository repository = mock(DeterministicPreviewRepository.class);
    final DeterministicPreviewCodec proofCodec = new DeterministicPreviewCodec(new ObjectMapper(), "test-v1",
            "deterministic-preview-integrity-key-material-32-bytes-minimum");
    final PreviewCodec catalogCodec = new PreviewCodec(new ObjectMapper());
    final ProjectRobotCatalogSnapshot catalog = CATALOG;
    DeterministicPreviewService service;

    @BeforeEach void setup() {
        var registry = new RobotCapabilityRegistry();
        service = new DeterministicPreviewService(authorization, validation,
                new DeterministicScenarioMappingService(registry, new RobotPlanValidator()),
                new DeterministicRobotPlanAssembler(registry, new RobotPlanValidator()), repository,
                proofCodec, catalogCodec, Duration.ofMinutes(10));
        when(authorization.authorize(PROJECT)).thenReturn(ACTOR);
        when(validation.designCatalog(PROJECT)).thenReturn(catalog);

    }

    DeterministicPreviewRequest request() {
        return new DeterministicPreviewRequest("  Vérifier élèves  ", "  Flux de lecture  ", List.of(
                new DeterministicPreviewRequest.Step(com.scholarmba.ai.robot.specification.BusinessCapabilityType.NAVIGATION,
                        Map.of("route", "/eleves")),
                new DeterministicPreviewRequest.Step(com.scholarmba.ai.robot.specification.BusinessCapabilityType.PAGE_TITLE_VERIFICATION,
                        Map.of("expectedTitle", "Élèves"))));
    }

    @Test void persistsServerOwnedProofAndReturnsValidatedPlanWithTenMinuteExpiry() {
        var receipt = service.create(PROJECT, request());
        var captured = ArgumentCaptor.forClass(DeterministicPreviewEvidence.class);
        verify(repository).insert(captured.capture(), anyString(), anyString());
        var evidence = captured.getValue();
        assertThat(receipt.previewId()).isEqualTo(evidence.id());
        assertThat(receipt.projectId()).isEqualTo(PROJECT);
        assertThat(receipt.generationMode()).isEqualTo("DETERMINISTIC");
        assertThat(receipt.validation().status()).isEqualTo("VALID");
        assertThat(receipt.validation().diagnostics()).isEmpty();
        assertThat(receipt.assembly().plan().steps()).hasSize(2);
        assertThat(receipt.assembly().traces()).extracting(trace -> trace.businessStepIndex()).containsExactly(0, 1);
        assertThat(evidence.scenarioName()).isEqualTo("Vérifier élèves");
        assertThat(evidence.businessDescription()).isEqualTo("Flux de lecture");
        assertThat(evidence.actor()).isEqualTo(ACTOR);
        assertThat(evidence.catalogHash()).hasSize(64);
        assertThat(evidence.schemaVersion()).isEqualTo(2);
        assertThat(evidence.certificationAttestationHash()).isNull();
        assertThat(evidence.logicalCatalog()).isEqualTo(com.scholarmba.ai.robot.catalog.project.LogicalCatalogSnapshot.from(catalog));
        verifyNoInteractions(certifications);
        assertThat(evidence.generationMode()).isEqualTo("DETERMINISTIC");
        assertThat(evidence.mapping().structuredSteps()).hasSize(2);
        assertThat(proofCodec.verify(evidence, proofCodec.authenticate(evidence))).isTrue();
        assertThat(Duration.between(evidence.createdAt(), evidence.expiresAt())).isEqualTo(Duration.ofMinutes(10));
        assertThat(receipt.expiresAt()).isEqualTo(evidence.expiresAt());
        var order = org.mockito.Mockito.inOrder(authorization, validation, certifications, repository);
        order.verify(authorization).authorize(PROJECT);
        order.verify(validation).lock(PROJECT);
        order.verify(validation, org.mockito.Mockito.times(2)).designCatalog(PROJECT);
        order.verify(repository).insert(eq(evidence), eq(proofCodec.encode(evidence)), eq(proofCodec.authenticate(evidence)));
    }

    @Test void sameDefinitionAndCatalogProduceTheSameOrderedPlan() {
        var first = service.create(PROJECT, request());
        var second = service.create(PROJECT, request());
        assertThat(first.assembly().plan()).isEqualTo(second.assembly().plan());
        assertThat(first.assembly().traces()).isEqualTo(second.assembly().traces());
    }

    @Test void deniedActorAndIneligibleCatalogNeverPersist() {
        doThrow(new PreviewException(403, "PROJECT_FORBIDDEN")).when(authorization).authorize(PROJECT);
        assertThatThrownBy(() -> service.create(PROJECT, request())).hasMessage("PROJECT_FORBIDDEN");
        verifyNoInteractions(validation, certifications, repository);
    }

    @Test void routeOutsideProjectCatalogIsRejectedWithoutPersistence() {
        var invalid = new DeterministicPreviewRequest("Route invalide", null, List.of(
                new DeterministicPreviewRequest.Step(com.scholarmba.ai.robot.specification.BusinessCapabilityType.NAVIGATION,
                        Map.of("route", "/not-allowed")),
                new DeterministicPreviewRequest.Step(com.scholarmba.ai.robot.specification.BusinessCapabilityType.SHELL_VERIFICATION,
                        Map.of())));
        assertThatThrownBy(() -> service.create(PROJECT, invalid)).hasMessage("PARAMETER_INVALID");
        verify(repository, never()).insert(any(), anyString(), anyString());
    }

    @Test void unavailableCapabilityAndInvalidBusinessParameterAreRejected() {
        var noTitleKeyword = new ProjectRobotCatalogSnapshot(catalog.projectId(), catalog.configurationVersion(),
                catalog.profile(), catalog.resources(), catalog.keywords().stream()
                        .filter(keyword -> !keyword.name().equals("Verifier le titre de page")).toList());
        when(validation.designCatalog(PROJECT)).thenReturn(noTitleKeyword);
        assertThatThrownBy(() -> service.create(PROJECT, request())).hasMessage("CAPABILITY_NOT_AVAILABLE");
        verify(repository, never()).insert(any(), anyString(), anyString());

        when(validation.designCatalog(PROJECT)).thenReturn(catalog);
        var tooLongTitle = new DeterministicPreviewRequest("Titre trop long", null, List.of(
                new DeterministicPreviewRequest.Step(com.scholarmba.ai.robot.specification.BusinessCapabilityType.NAVIGATION,
                        Map.of("route", "/eleves")),
                new DeterministicPreviewRequest.Step(com.scholarmba.ai.robot.specification.BusinessCapabilityType.PAGE_TITLE_VERIFICATION,
                        Map.of("expectedTitle", "t".repeat(121)))));
        assertThatThrownBy(() -> service.create(PROJECT, tooLongTitle)).hasMessage("PARAMETER_INVALID");
        verify(repository, never()).insert(any(), anyString(), anyString());
    }

    @Test void invalidLogicalCatalogNeverPersists() {
        when(validation.designCatalog(PROJECT)).thenThrow(new ProjectRobotCatalogUnavailableException(
                "Validation obsolète", "CATALOG_VALIDATION_OBSOLETE", catalog.configurationVersion()));
        assertThatThrownBy(() -> service.create(PROJECT, request()))
                .isInstanceOf(ProjectRobotCatalogUnavailableException.class);
        verify(repository, never()).insert(any(), anyString(), anyString());
    }

    @Test void catalogChangedBeforePersistenceIsRejected() {
        var changed = new ProjectRobotCatalogSnapshot(catalog.projectId(), catalog.configurationVersion() + 1,
                catalog.profile(), catalog.resources(), catalog.keywords());
        when(validation.designCatalog(PROJECT)).thenReturn(catalog, changed);
        assertThatThrownBy(() -> service.create(PROJECT, request())).hasMessage("PREVIEW_CATALOG_CHANGED");
        verify(repository, never()).insert(any(), anyString(), anyString());
    }

    @Test void signingConfigurationMustBePresentBeforePersistence() {
        var unavailable = new DeterministicPreviewCodec(new ObjectMapper(), "", "");
        service = new DeterministicPreviewService(authorization, validation,
                new DeterministicScenarioMappingService(new RobotCapabilityRegistry(), new RobotPlanValidator()),
                new DeterministicRobotPlanAssembler(new RobotCapabilityRegistry(), new RobotPlanValidator()),
                repository, unavailable, catalogCodec, Duration.ofMinutes(10));
        assertThatThrownBy(() -> service.create(PROJECT, request()))
                .hasMessage("DETERMINISTIC_PREVIEW_SIGNING_UNAVAILABLE");
        verify(repository, never()).insert(any(), anyString(), anyString());
    }
}
