package com.scholarmba.ai.project.security;

import com.scholarmba.ai.robot.preview.PreviewException;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Fail-closed adapter until the security phase supplies a real identity provider. */
@Component
public class LocalDraftSecurity implements CurrentActorProvider, ProjectAuthorizationService {
    public static final String CREATOR_GRANTS = "edupilot.security.local-mock.creator-project-grants.enabled";
    private final boolean enabled;
    private final boolean creatorGrantsEnabled;
    private final ProjectActorPermissionRepository grants;
    private final ActorIdentity actor;
    private final Set<UUID> projects;
    private final Set<Permission> permissions;

    public LocalDraftSecurity(Environment environment) { this(environment, null); }

    @Autowired
    public LocalDraftSecurity(Environment environment, ProjectActorPermissionRepository grants) {
        this.grants = grants;
        creatorGrantsEnabled = environment.getProperty(CREATOR_GRANTS, Boolean.class, false);
        enabled = environment.getProperty("edupilot.security.local-mock.enabled", Boolean.class, false);
        if (creatorGrantsEnabled && (!enabled || grants == null))
            throw new IllegalStateException("Creator grants require explicit local identity and persistent repository");
        if (enabled && environment.getProperty("edupilot.security.shared.required", Boolean.class, false))
            throw new IllegalStateException("LOCAL_IDENTITY_FORBIDDEN_IN_SHARED_ENVIRONMENT");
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

    public boolean creatorGrantsEnabled() { return creatorGrantsEnabled; }
    public Set<Permission> creatorPermissions() {
        if (!creatorGrantsEnabled) return Set.of();
        // Explicit lifecycle set, intersected with configuration; no wildcard or implicit future permission.
        var result = java.util.EnumSet.of(Permission.PROJECT_ACCESS, Permission.CREATE_DRAFT,
                Permission.VALIDATE_SCENARIO, Permission.PREPARE_ROBOT_SOURCE,
                Permission.PUBLISH_SCENARIO, Permission.EXECUTE_SCENARIO);
        result.retainAll(permissions);
        if (!result.contains(Permission.PROJECT_ACCESS))
            throw new PreviewException(403, "PROJECT_CREATION_ACCESS_NOT_CONFIGURED");
        return Set.copyOf(result);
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
        if (!currentActor().equals(supplied) || !permissions.contains(permission))
            throw new PreviewException(403, "PROJECT_PERMISSION_DENIED");
        if (projects.contains(projectId)) return; // preserve the exact historical allowlist policy
        if (creatorGrantsEnabled && grants.contains(supplied, projectId, permission)) return;
        throw new PreviewException(403, "PROJECT_PERMISSION_DENIED");
    }
}
