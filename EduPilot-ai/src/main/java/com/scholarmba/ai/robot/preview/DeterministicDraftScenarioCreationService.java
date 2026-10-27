package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.robot.scenario.persistence.RobotScenarioPersistenceRepository;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Creates the same versioned DRAFT as the AI flow, from an authenticated deterministic proof. */
@Service
public class DeterministicDraftScenarioCreationService {
    private final RobotPlanPreviewService authorization;
    private final PreviewValidationService validation;
    private final RobotPlanPreviewRepository previews;
    private final DeterministicPreviewRepository deterministicPreviews;
    private final RobotScenarioPersistenceRepository scenarios;
    private final DeterministicPreviewProofVerifier proofVerifier;
    private final DeterministicPreviewSemanticValidator semanticValidator;
    private final PreviewCodec codec;

    public DeterministicDraftScenarioCreationService(RobotPlanPreviewService authorization,
            PreviewValidationService validation, RobotPlanPreviewRepository previews,
            DeterministicPreviewRepository deterministicPreviews, RobotScenarioPersistenceRepository scenarios,
            DeterministicPreviewProofVerifier proofVerifier, DeterministicPreviewSemanticValidator semanticValidator,
            PreviewCodec codec) {
        this.authorization = authorization;
        this.validation = validation;
        this.previews = previews;
        this.deterministicPreviews = deterministicPreviews;
        this.scenarios = scenarios;
        this.proofVerifier = proofVerifier;
        this.semanticValidator = semanticValidator;
        this.codec = codec;
    }

    @Transactional
    public DraftScenarioCreationService.DraftReceipt create(UUID projectId, DeterministicDraftRequest request) {
        ActorIdentity actor = authorization.authorize(projectId);
        if (request == null || request.previewId() == null || request.businessName() == null
                || request.businessName().isBlank() || request.businessName().length() > 160
                || request.businessDescription() == null || request.businessDescription().isBlank()
                || request.businessDescription().length() > 4000)
            throw new PreviewException(400, "INVALID_DRAFT_METADATA");

        var command = new CanonicalRequest("DETERMINISTIC", projectId, request.previewId(), actor,
                request.businessName().trim(), request.businessDescription().trim());
        validation.lock(projectId); // project -> shared resources -> preview row -> new scenario/version.
        var stored = previews.lock(projectId, request.previewId())
                .orElseThrow(() -> new PreviewException(404, "PREVIEW_NOT_FOUND"));

        if (stored.consumedAt() != null) {
            proofVerifier.verifyConsumed(stored, projectId, actor, stored.scenarioId(), stored.versionId());
            if (!codec.hash(command).equals(stored.requestHash()))
                throw new PreviewException(409, "PREVIEW_ALREADY_CONSUMED");
            var existing = scenarios.findVersionById(projectId, stored.versionId())
                    .orElseThrow(() -> new PreviewException(409, "PREVIEW_RESULT_MISSING"));
            if (!existing.scenarioId().equals(stored.scenarioId()))
                throw new PreviewException(409, "PREVIEW_RESULT_MISSING");
            return new DraftScenarioCreationService.DraftReceipt(stored.scenarioId(), existing.id(),
                    existing.versionNumber(), existing.publicationStatus().name());
        }

        var evidence = proofVerifier.verify(stored, projectId, actor, Instant.now());
        var catalog = evidence.schemaVersion() == 2 ? validation.designCatalog(projectId) : validation.catalog(projectId);
        var validated = semanticValidator.validate(evidence, projectId, catalog);
        if (!evidence.expiresAt().isAfter(Instant.now())) throw new PreviewException(410, "PREVIEW_EXPIRED");
        var currentCatalog = evidence.schemaVersion() == 2 ? validation.designCatalog(projectId) : validation.catalog(projectId);
        semanticValidator.validate(evidence, projectId, currentCatalog);
        if (!evidence.expiresAt().isAfter(Instant.now())) throw new PreviewException(410, "PREVIEW_EXPIRED");

        var scenario = scenarios.createScenario(UUID.randomUUID(), projectId, command.businessName(), actor.id());
        var version = scenarios.createNextVersion(UUID.randomUUID(), scenario.id(), projectId,
                command.businessDescription(), codec.encode(validated.assembly().plan()), null, null,
                currentCatalog.configurationVersion());
        String evidenceJson = stored.evidence();
        deterministicPreviews.provenance(version.id(), evidence, evidenceJson, stored.integrityHash());
        // The DB row lock and conditional UPDATE make consumption part of this same transaction.
        previews.consume(projectId, request.previewId(), codec.hash(command), scenario.id(), version.id());
        return new DraftScenarioCreationService.DraftReceipt(scenario.id(), version.id(), version.versionNumber(),
                version.publicationStatus().name());
    }

    private record CanonicalRequest(String generationMode, UUID projectId, UUID previewId, ActorIdentity actor,
            String businessName, String businessDescription) { }
}
