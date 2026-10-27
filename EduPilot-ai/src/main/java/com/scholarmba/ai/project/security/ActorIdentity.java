package com.scholarmba.ai.project.security;

import java.util.Objects;
import java.util.UUID;

public record ActorIdentity(UUID id, Origin origin) {
    public enum Origin { SIMULATED, AUTHENTICATED }
    public ActorIdentity { Objects.requireNonNull(id); Objects.requireNonNull(origin); }
}
