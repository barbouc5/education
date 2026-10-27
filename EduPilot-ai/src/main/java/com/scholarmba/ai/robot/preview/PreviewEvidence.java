package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.robot.specification.*;
import java.time.Instant;
import java.util.UUID;

/** Versioned server evidence; never accepted as an HTTP request. */
public record PreviewEvidence(int schemaVersion, UUID id, UUID projectId, ActorIdentity actor,
        Instant createdAt, Instant expiresAt, String businessRequest, BusinessTestUnderstanding understanding,
        BusinessUnderstandingValidationResult validation, RobotPlanAssemblyResult assembly,
        String catalogHash, String certificationHash) { }
