package com.scholarmba.ai.robot.preview;

import java.time.Instant;
import java.util.UUID;

public record StoredPreview(UUID id, UUID projectId, UUID actorId, String actorOrigin, Instant expiresAt,
        String evidence, String integrityHash, String requestHash, UUID scenarioId, UUID versionId, Instant consumedAt) { }
