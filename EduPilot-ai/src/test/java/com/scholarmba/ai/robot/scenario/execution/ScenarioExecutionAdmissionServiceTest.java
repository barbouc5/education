package com.scholarmba.ai.robot.scenario.execution;

import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotResource;
import com.scholarmba.ai.robot.catalog.certification.CertificationProperties;
import com.scholarmba.ai.robot.preview.PreviewCodec;
import com.scholarmba.ai.robot.preview.PreviewEvidence;
import com.scholarmba.ai.robot.preview.PreviewException;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.scenario.preparation.*;
import com.scholarmba.ai.robot.scenario.publication.PublicationContracts;
import com.scholarmba.ai.robot.scenario.publication.ScenarioPublicationRepository;
import com.scholarmba.ai.robot.service.RobotSuiteStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ScenarioExecutionAdmissionServiceTest {
    private final UUID project = UUID.randomUUID(), scenarioId = UUID.randomUUID(), versionId = UUID.randomUUID();
    private final ActorIdentity actor = new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.AUTHENTICATED);
    private final Instant publishedAt = Instant.parse("2026-10-22T12:00:00Z");
    private final String source = "*** Test Cases ***\nAllowed\n    No Operation\n";
    private final String sourceHash = ScenarioSourcePreparationService.sha256(source.getBytes(StandardCharsets.UTF_8));
    private DeterministicScenarioVerifier verifier;
    private ScenarioPreparationRepository preparation;
    private ScenarioPublicationRepository publications;
    private RobotSuiteStorage storage;
    private PreviewCodec codec;
    private com.scholarmba.ai.robot.catalog.certification.CertificationRepository certificates;
    private ScenarioExecutionAdmissionService service;
    private PreparationContracts.SourcePreparation prepared;
    private PublicationContracts.Reservation reservation;

    @BeforeEach
    void setUp() {
        verifier = mock(DeterministicScenarioVerifier.class);
        preparation = mock(ScenarioPreparationRepository.class);
        publications = mock(ScenarioPublicationRepository.class);
        storage = mock(RobotSuiteStorage.class);
        codec = mock(PreviewCodec.class);
        var certification = new CertificationProperties(); certification.setImageDigest("sha256:" + "f".repeat(64));
        certificates = mock(com.scholarmba.ai.robot.catalog.certification.CertificationRepository.class);
        when(certificates.findLatest(project, 7)).thenReturn(Optional.of(
                new com.scholarmba.ai.robot.catalog.certification.CertificationRepository.StoredCertification(
                        "manifest", "nonce", "{}", Instant.now().plusSeconds(600))));
        when(certificates.containsAttestation(project, 7, "c".repeat(64))).thenReturn(true);
        service = new ScenarioExecutionAdmissionService(verifier, preparation, publications, storage, codec, certification, certificates);

        var scenario = new StoredRobotScenario(scenarioId, project, "Allowed", RobotScenarioStatus.ACTIVE,
                actor.id(), publishedAt.minusSeconds(100), publishedAt.minusSeconds(10));
        var version = new StoredRobotScenarioVersion(versionId, scenarioId, project, 1, "description", "{}", source,
                sourceHash, 7, RobotScenarioVersionPublicationStatus.PUBLISHED, "scenario.robot", publishedAt,
                publishedAt.minusSeconds(50));
        PreviewEvidence evidence = mock(PreviewEvidence.class);
        when(evidence.certificationHash()).thenReturn("c".repeat(64));
        var catalog = new ProjectRobotCatalogSnapshot(project, 7, null,
                List.of(new ProjectRobotResource(UUID.randomUUID(), "common", "Common", "common.robot", "d".repeat(64), 0)),
                List.of());
        when(verifier.verifyPublished(project, scenarioId, versionId)).thenReturn(
                new PreparationContracts.VerifiedDraft(scenario, version, evidence, catalog, "content-hash"));

        UUID validationId = UUID.randomUUID();
        prepared = new PreparationContracts.SourcePreparation(project, scenarioId, versionId, validationId,
                "content-hash", actor, "preparation-request", sourceHash, source.getBytes(StandardCharsets.UTF_8).length,
                ScenarioSourcePreparationService.GENERATOR_VERSION, "c".repeat(64), publishedAt.minusSeconds(20));
        when(preparation.preparation(project, versionId)).thenReturn(Optional.of(
                new PreparationContracts.PreparationRow(prepared, "preparation-integrity")));
        var validation = new PreparationContracts.BusinessValidation(validationId, project, scenarioId, versionId,
                "content-hash", actor, "business-key", "business-request", publishedAt.minusSeconds(30));
        when(preparation.validation(project, versionId, validationId)).thenReturn(Optional.of(
                new PreparationContracts.ValidationRow(validation, "business-integrity")));
        reservation = new PublicationContracts.Reservation(UUID.randomUUID(), project, scenarioId, versionId, actor,
                "publication-request", "content-hash", "preparation-integrity", sourceHash,
                source.getBytes(StandardCharsets.UTF_8).length, "scenario.robot", publishedAt.minusSeconds(10));
        when(publications.find(project, versionId)).thenReturn(Optional.of(
                new PublicationContracts.Operation(reservation, PublicationContracts.State.PUBLISHED, publishedAt)));
        when(storage.matchesPublishedContent("scenario.robot", source)).thenReturn(true);
        when(codec.hash(any())).thenAnswer(invocation -> {
            Object value = invocation.getArgument(0);
            if (value == prepared) return "preparation-integrity";
            if (value == validation) return "business-integrity";
            return switch (value.getClass().getSimpleName()) {
                case "PreparationCommand" -> "preparation-request";
                case "PublicationCommand" -> "publication-request";
                default -> "unexpected";
            };
        });
    }

    @Test
    void admitsOnlyCompleteCurrentDeterministicEvidence() {
        var result = service.admit(project, scenarioId, versionId);
        assertThat(result.suiteReference()).isEqualTo("scenario.robot");
        assertThat(result.suiteSha256()).isEqualTo(sourceHash);
        assertThat(result.suiteBytes()).isEqualTo(source.getBytes(StandardCharsets.UTF_8).length);
        assertThat(result.resources()).extracting(r -> r.relativePath()).containsExactly("common.robot");
        verify(verifier).authorize(project, com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.EXECUTE_SCENARIO);
    }

    @Test
    void acceptsPreparationCertificationArchivedBeforePreviewCertificationWasRenewed() {
        prepared = new PreparationContracts.SourcePreparation(project, scenarioId, versionId, prepared.validationId(),
                prepared.contentHash(), actor, prepared.requestHash(), sourceHash, source.getBytes(StandardCharsets.UTF_8).length,
                ScenarioSourcePreparationService.GENERATOR_VERSION, "d".repeat(64), prepared.preparedAt());
        when(preparation.preparation(project, versionId)).thenReturn(Optional.of(
                new PreparationContracts.PreparationRow(prepared, "preparation-integrity")));
        when(certificates.containsAttestation(project, 7, "d".repeat(64))).thenReturn(true);

        assertThat(service.admit(project, scenarioId, versionId).suiteSha256()).isEqualTo(sourceHash);
    }

    @Test
    void rejectsPreparationCertificationHashWithoutPersistedProjectVersionAttestation() {
        prepared = new PreparationContracts.SourcePreparation(project, scenarioId, versionId, prepared.validationId(),
                prepared.contentHash(), actor, prepared.requestHash(), sourceHash, source.getBytes(StandardCharsets.UTF_8).length,
                ScenarioSourcePreparationService.GENERATOR_VERSION, "d".repeat(64), prepared.preparedAt());
        when(preparation.preparation(project, versionId)).thenReturn(Optional.of(
                new PreparationContracts.PreparationRow(prepared, "preparation-integrity")));

        assertThatThrownBy(() -> service.admit(project, scenarioId, versionId))
                .isInstanceOfSatisfying(PreviewException.class,
                        error -> assertThat(error.code()).isEqualTo("SOURCE_PREPARATION_INTEGRITY_INVALID"));
        verify(storage, never()).matchesPublishedContent(anyString(), anyString());
    }

    @Test
    void rejectsMissingOrSubstitutedArtifactAndV11Metadata() {
        when(storage.matchesPublishedContent("scenario.robot", source)).thenReturn(false);
        assertThatThrownBy(() -> service.admit(project, scenarioId, versionId))
                .isInstanceOfSatisfying(PreviewException.class,
                        error -> assertThat(error.code()).isEqualTo("SCENARIO_PUBLISHED_SOURCE_MISSING"));

        when(storage.matchesPublishedContent("scenario.robot", source)).thenReturn(true);
        var altered = new PublicationContracts.Reservation(reservation.id(), project, scenarioId, versionId, actor,
                reservation.requestHash(), reservation.contentHash(), reservation.preparationHash(), "e".repeat(64),
                reservation.sourceBytes(), reservation.fileName(), reservation.reservedAt());
        when(publications.find(project, versionId)).thenReturn(Optional.of(
                new PublicationContracts.Operation(altered, PublicationContracts.State.PUBLISHED, publishedAt)));
        assertThatThrownBy(() -> service.admit(project, scenarioId, versionId))
                .isInstanceOfSatisfying(PreviewException.class,
                        error -> assertThat(error.code()).isEqualTo("PUBLICATION_OPERATION_INTEGRITY_INVALID"));
    }

    @Test
    void propagatesArchivedUnpublishedPermissionAndExpiredV4RejectionsBeforeArtifactUse() {
        reset(verifier);
        when(verifier.authorize(project, com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.EXECUTE_SCENARIO))
                .thenThrow(new PreviewException(403, "PROJECT_PERMISSION_DENIED"));
        assertThatThrownBy(() -> service.admit(project, scenarioId, versionId))
                .isInstanceOfSatisfying(PreviewException.class,
                        error -> assertThat(error.code()).isEqualTo("PROJECT_PERMISSION_DENIED"));
        verify(verifier, never()).verifyPublished(any(), any(), any());

        for (String code : List.of("SCENARIO_ARCHIVED", "SCENARIO_VERSION_NOT_PUBLISHED", "CATALOG_CERTIFICATION_EXPIRED")) {
            reset(verifier);
            when(verifier.verifyPublished(project, scenarioId, versionId)).thenThrow(new PreviewException(409, code));
            assertThatThrownBy(() -> service.admit(project, scenarioId, versionId))
                    .isInstanceOfSatisfying(PreviewException.class, error -> assertThat(error.code()).isEqualTo(code));
        }
        verifyNoMoreInteractions(storage);
    }
}
