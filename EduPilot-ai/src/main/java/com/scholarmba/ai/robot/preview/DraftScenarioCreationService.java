package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.scenario.persistence.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.UUID;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.*;

@Service
public class DraftScenarioCreationService {
    private final CurrentActorProvider actors;
    private final ProjectAuthorizationService permissions;
    private final PreviewValidationService validation;
    private final RobotPlanPreviewRepository previews;
    private final RobotScenarioPersistenceRepository scenarios;
    private final PreviewCodec codec;

    public DraftScenarioCreationService(CurrentActorProvider actors, ProjectAuthorizationService permissions,
            PreviewValidationService validation, RobotPlanPreviewRepository previews,
            RobotScenarioPersistenceRepository scenarios, PreviewCodec codec) {
        this.actors = actors; this.permissions = permissions; this.validation = validation;
        this.previews = previews; this.scenarios = scenarios; this.codec = codec;
    }

    @Transactional
    public DraftReceipt create(UUID projectId, UUID previewId, String businessName, String businessDescription) {
        var actor = actors.currentActor();
        permissions.require(actor, projectId, PROJECT_ACCESS);
        permissions.require(actor, projectId, CREATE_DRAFT);
        if (previewId == null || businessName == null || businessName.isBlank() || businessName.length() > 160
                || businessDescription == null || businessDescription.isBlank() || businessDescription.length() > 4000)
            throw new PreviewException(400, "INVALID_DRAFT_METADATA");
        var request = new CanonicalRequest(projectId, previewId, actor, businessName.trim(), businessDescription.trim());
        validation.lock(projectId); // Global order: project -> sorted resources -> preview -> new scenario.
        var stored = previews.lock(projectId, previewId).orElseThrow(() -> new PreviewException(404, "PREVIEW_NOT_FOUND"));
        if (!actor.id().equals(stored.actorId()) || !actor.origin().name().equals(stored.actorOrigin()))
            throw new PreviewException(403, "PREVIEW_ACTOR_MISMATCH");
        var evidence = codec.decode(stored.evidence(), PreviewEvidence.class);
        if (!codec.hash(evidence).equals(stored.integrityHash()) || !previewId.equals(evidence.id())
                || !projectId.equals(evidence.projectId()) || !actor.equals(evidence.actor())
                || !stored.expiresAt().equals(evidence.expiresAt()))
            throw new PreviewException(409, "PREVIEW_INTEGRITY_INVALID");
        String requestHash = codec.hash(request);
        // An authorized retry remains available after expiration; it does not persist anything new.
        if (stored.consumedAt() != null) {
            if (!requestHash.equals(stored.requestHash())) throw new PreviewException(409, "PREVIEW_ALREADY_CONSUMED");
            var existing = scenarios.findVersionById(projectId, stored.versionId())
                    .orElseThrow(() -> new PreviewException(409, "PREVIEW_RESULT_MISSING"));
            if (!existing.scenarioId().equals(stored.scenarioId())) throw new PreviewException(409, "PREVIEW_RESULT_MISSING");
            return new DraftReceipt(stored.scenarioId(), existing.id(), existing.versionNumber(), existing.publicationStatus().name());
        }
        if (!evidence.expiresAt().isAfter(Instant.now())) throw new PreviewException(410, "PREVIEW_EXPIRED");
        var catalog = validation.catalog(projectId);
        validation.validate(evidence, catalog);
        // Check time again after all validation, immediately before persistence.
        if (!evidence.expiresAt().isAfter(Instant.now())) throw new PreviewException(410, "PREVIEW_EXPIRED");
        validation.catalog(projectId); // Recheck time-sensitive V4 eligibility immediately before inserts.
        var scenario = scenarios.createScenario(UUID.randomUUID(), projectId, request.businessName(), actor.id());
        var version = scenarios.createNextVersion(UUID.randomUUID(), scenario.id(), projectId, request.businessDescription(),
                codec.encode(evidence.assembly().plan()), null, null, catalog.configurationVersion());
        previews.provenance(version.id(), evidence, codec.encode(evidence), stored.integrityHash());
        previews.consume(projectId, previewId, requestHash, scenario.id(), version.id());
        return new DraftReceipt(scenario.id(), version.id(), version.versionNumber(), version.publicationStatus().name());
    }

    private record CanonicalRequest(UUID projectId, UUID previewId, ActorIdentity actor, String businessName, String businessDescription) { }
    public record DraftReceipt(UUID scenarioId, UUID versionId, int versionNumber, String publicationStatus) { }
}
