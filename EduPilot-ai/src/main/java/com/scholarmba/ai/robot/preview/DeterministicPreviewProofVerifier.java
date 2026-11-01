package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.security.ActorIdentity;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Server-side verifier for persisted, unconsumed deterministic preview evidence. */
@Component
public class DeterministicPreviewProofVerifier {
    private final DeterministicPreviewCodec codec;

    public DeterministicPreviewProofVerifier(DeterministicPreviewCodec codec) {
        this.codec = codec;
    }

    public DeterministicPreviewEvidence verify(StoredPreview row, UUID projectId, ActorIdentity actor, Instant now) {
        if (now == null) throw new PreviewException(400, "PREVIEW_TIME_REQUIRED");
        DeterministicPreviewEvidence evidence = verifyAuthenticity(row, projectId, actor);
        if (row.consumedAt() != null) throw new PreviewException(409, "PREVIEW_ALREADY_CONSUMED");
        if (!row.expiresAt().isAfter(now)) throw new PreviewException(410, "PREVIEW_EXPIRED");
        return evidence;
    }

    /** Verifies a consumed proof for idempotent retries and versioned lifecycle reads. */
    public DeterministicPreviewEvidence verifyConsumed(StoredPreview row, UUID projectId, ActorIdentity actor,
            UUID scenarioId, UUID versionId) {
        if (scenarioId == null || versionId == null)
            throw new PreviewException(409, "DETERMINISTIC_PREVIEW_CONSUMPTION_INVALID");
        DeterministicPreviewEvidence evidence = verifyAuthenticity(row, projectId, actor);
        if (row.consumedAt() == null || !scenarioId.equals(row.scenarioId()) || !versionId.equals(row.versionId()))
            throw new PreviewException(409, "DETERMINISTIC_PREVIEW_CONSUMPTION_INVALID");
        return evidence;
    }

    private DeterministicPreviewEvidence verifyAuthenticity(StoredPreview row, UUID projectId, ActorIdentity actor) {
        if (row == null || projectId == null || actor == null
                || !projectId.equals(row.projectId())) throw new PreviewException(404, "PREVIEW_NOT_FOUND");
        DeterministicPreviewEvidence evidence = codec.decode(row.evidence(), DeterministicPreviewEvidence.class);
        if (evidence == null || row.id() == null || row.actorId() == null || row.actorOrigin() == null || row.expiresAt() == null)
            throw new PreviewException(409, "DETERMINISTIC_PREVIEW_INTEGRITY_INVALID");
        if (!codec.knowsKey(evidence.integrityKeyId()))
            throw new PreviewException(409, "DETERMINISTIC_PREVIEW_KEY_UNKNOWN");
        if (!codec.verify(evidence, row.integrityHash())
                || (evidence.schemaVersion() != 1 && evidence.schemaVersion() != 2 && evidence.schemaVersion() != 3)
                || (evidence.schemaVersion() == 2 ? evidence.logicalCatalog() == null : evidence.logicalCatalog() != null)
                || !"DETERMINISTIC".equals(evidence.generationMode())
                || !row.id().equals(evidence.id())
                || !projectId.equals(evidence.projectId())
                || !actor.equals(evidence.actor())
                || !row.actorId().equals(evidence.actor().id())
                || !row.actorOrigin().equals(evidence.actor().origin().name())
                || !row.expiresAt().equals(evidence.expiresAt()))
            throw new PreviewException(409, "DETERMINISTIC_PREVIEW_INTEGRITY_INVALID");
        return evidence;
    }
}
