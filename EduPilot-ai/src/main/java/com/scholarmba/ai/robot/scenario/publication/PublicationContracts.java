package com.scholarmba.ai.robot.scenario.publication;

import com.scholarmba.ai.project.security.ActorIdentity;
import java.time.Instant;
import java.util.UUID;

public final class PublicationContracts {
    private PublicationContracts() { }
    public enum State { RESERVED, ARTIFACT_READY, PUBLISHED }
    public record Reservation(UUID id, UUID projectId, UUID scenarioId, UUID versionId, ActorIdentity actor,
            String requestHash, String contentHash, String preparationHash, String sourceSha256, long sourceBytes,
            String fileName, Instant reservedAt) { }
    public record Operation(Reservation reservation, State state, Instant publishedAt) { }
}
