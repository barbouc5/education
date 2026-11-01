package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.robot.scenario.persistence.RobotScenarioPersistenceRepository;
import com.scholarmba.ai.robot.scenario.persistence.RobotScenarioStatus;
import com.scholarmba.ai.robot.scenario.preparation.ScenarioPreparationRepository;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A new proof defines the new version; the historical base is ancestry, never a plan to copy. */
@Service
public class DeterministicDraftVersionCreationService {
    private final RobotPlanPreviewService authorization;
    private final PreviewValidationService validation;
    private final ScenarioPreparationRepository locks;
    private final RobotPlanPreviewRepository previews;
    private final DeterministicPreviewRepository deterministicPreviews;
    private final RobotScenarioPersistenceRepository scenarios;
    private final DeterministicVersionLineageRepository lineage;
    private final DeterministicPreviewProofVerifier proofs;
    private final DeterministicPreviewSemanticValidator semantic;
    private final PreviewCodec codec;

    public DeterministicDraftVersionCreationService(RobotPlanPreviewService authorization,
            PreviewValidationService validation, ScenarioPreparationRepository locks,
            RobotPlanPreviewRepository previews, DeterministicPreviewRepository deterministicPreviews,
            RobotScenarioPersistenceRepository scenarios, DeterministicVersionLineageRepository lineage,
            DeterministicPreviewProofVerifier proofs, DeterministicPreviewSemanticValidator semantic, PreviewCodec codec) {
        this.authorization = authorization; this.validation = validation; this.locks = locks;
        this.previews = previews; this.deterministicPreviews = deterministicPreviews; this.scenarios = scenarios;
        this.lineage = lineage; this.proofs = proofs; this.semantic = semantic; this.codec = codec;
    }

    @Transactional
    public DraftScenarioCreationService.DraftReceipt create(UUID project, UUID scenarioId,
            DeterministicVersionDraftRequest request) {
        ActorIdentity actor = authorization.authorize(project);
        if (request == null || request.previewId() == null || request.baseVersionId() == null
                || request.businessDescription() == null || request.businessDescription().isBlank()
                || request.businessDescription().length() > 4000)
            throw new PreviewException(400, "INVALID_DRAFT_METADATA");
        var command = new VersionCommand("DETERMINISTIC_VERSION", project, scenarioId, request.previewId(),
                request.baseVersionId(), actor, request.businessDescription().trim());
        String requestHash = codec.hash(command);

        // Same prefix as DeterministicScenarioVerifier: project -> resources -> scenario -> base version.
        // Only then lock the preview. The old creation path subsequently locks a NEW scenario, so
        // it cannot hold an existing scenario while waiting for this preview. Version allocation
        // below reuses our parent lock; archive and historical version creation never wait on a preview.
        validation.lock(project);
        locks.lockScenarioAndVersion(project, scenarioId, request.baseVersionId());
        var scenario = scenarios.findScenario(project, scenarioId)
                .orElseThrow(() -> new PreviewException(404, "SCENARIO_NOT_FOUND"));
        var base = scenarios.findVersionById(project, request.baseVersionId())
                .orElseThrow(() -> new PreviewException(404, "SCENARIO_VERSION_NOT_FOUND"));
        if (!project.equals(scenario.projectId()) || !project.equals(base.projectId())
                || !scenarioId.equals(base.scenarioId()))
            throw new PreviewException(404, "SCENARIO_VERSION_NOT_FOUND");
        if (scenario.status() != RobotScenarioStatus.ACTIVE)
            throw new PreviewException(409, "SCENARIO_ARCHIVED");
        var stored = previews.lock(project, request.previewId())
                .orElseThrow(() -> new PreviewException(404, "PREVIEW_NOT_FOUND"));
        if (stored.consumedAt() != null) {
            proofs.verifyConsumed(stored, project, actor, stored.scenarioId(), stored.versionId());
            if (!requestHash.equals(stored.requestHash()) || !scenarioId.equals(stored.scenarioId()))
                throw new PreviewException(409, "PREVIEW_ALREADY_CONSUMED");
            var existing = scenarios.findVersionById(project, stored.versionId())
                    .orElseThrow(() -> new PreviewException(409, "PREVIEW_RESULT_MISSING"));
            var ancestry = lineage.find(project, scenarioId, existing.id())
                    .orElseThrow(() -> new PreviewException(409, "PREVIEW_RESULT_MISSING"));
            if (!scenarioId.equals(existing.scenarioId()) || !request.baseVersionId().equals(ancestry.baseVersionId())
                    || !requestHash.equals(ancestry.requestHash()))
                throw new PreviewException(409, "PREVIEW_RESULT_MISSING");
            return receipt(scenarioId, existing);
        }

        var evidence = proofs.verify(stored, project, actor, Instant.now());
        var catalog = evidence.schemaVersion() == 2 ? validation.designCatalog(project) : validation.catalog(project);
        var validated = semantic.validate(evidence, project, catalog);
        if (!evidence.expiresAt().isAfter(Instant.now())) throw new PreviewException(410, "PREVIEW_EXPIRED");
        var current = evidence.schemaVersion() == 2 ? validation.designCatalog(project) : validation.catalog(project);
        semantic.validate(evidence, project, current);
        if (!evidence.expiresAt().isAfter(Instant.now())) throw new PreviewException(410, "PREVIEW_EXPIRED");

        var version = scenarios.createNextVersion(UUID.randomUUID(), scenarioId, project, command.businessDescription(),
                codec.encode(validated.assembly().plan()), null, null, current.configurationVersion());
        deterministicPreviews.provenance(version.id(), evidence, stored.evidence(), stored.integrityHash());
        lineage.insert(project, scenarioId, version.id(), base.id(), requestHash);
        previews.consume(project, request.previewId(), requestHash, scenarioId, version.id());
        return receipt(scenarioId, version);
    }

    private static DraftScenarioCreationService.DraftReceipt receipt(UUID scenario,
            com.scholarmba.ai.robot.scenario.persistence.StoredRobotScenarioVersion version) {
        return new DraftScenarioCreationService.DraftReceipt(scenario, version.id(), version.versionNumber(),
                version.publicationStatus().name());
    }

    private record VersionCommand(String operation, UUID projectId, UUID scenarioId, UUID previewId,
            UUID baseVersionId, ActorIdentity actor, String businessDescription) { }
}
