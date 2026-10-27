package com.scholarmba.ai.project.security;

import com.scholarmba.ai.robot.preview.PreviewException;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Fail-closed adapter until the security phase supplies a real identity provider. */
@Component
public class LocalDraftSecurity implements CurrentActorProvider, ProjectAuthorizationService {
    private final boolean enabled;
    private final ActorIdentity actor;
    private final Set<UUID> projects;
    private final Set<Permission> permissions;

    public LocalDraftSecurity(Environment environment) {
        enabled = environment.getProperty("edupilot.security.local-mock.enabled", Boolean.class, false);
        if (enabled) {
            Set<String> profiles = Set.copyOf(Arrays.asList(environment.getActiveProfiles()));
            // An allowlist also rejects prod, production, staging and mixed environments.
            if (!profiles.contains("local") || !Set.of("local", "test").containsAll(profiles)) {
                throw new IllegalStateException("Local security mock requires only the local or test profile");
            }
            actor = new ActorIdentity(UUID.fromString(environment.getRequiredProperty("edupilot.security.local-mock.actor-id")),
                    ActorIdentity.Origin.SIMULATED);
            projects = values(environment, "projects").stream().map(UUID::fromString).collect(Collectors.toUnmodifiableSet());
            permissions = values(environment, "permissions").stream().map(Permission::valueOf).collect(Collectors.toUnmodifiableSet());
            if (projects.isEmpty() || permissions.isEmpty()) throw new IllegalStateException("Explicit local projects and permissions required");
        } else {
            actor = null; projects = Set.of(); permissions = Set.of();
        }
    }

    private Set<String> values(Environment environment, String suffix) {
        return Arrays.stream(environment.getProperty("edupilot.security.local-mock." + suffix, "").split(","))
                .map(String::trim).filter(value -> !value.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    @Override public ActorIdentity currentActor() {
        if (!enabled) throw new PreviewException(503, "DRAFT_SECURITY_UNAVAILABLE");
        return actor;
    }

    @Override public void require(ActorIdentity supplied, UUID projectId, Permission permission) {
        if (!currentActor().equals(supplied) || !projects.contains(projectId) || !permissions.contains(permission))
            throw new PreviewException(403, "PROJECT_PERMISSION_DENIED");
    }
}
