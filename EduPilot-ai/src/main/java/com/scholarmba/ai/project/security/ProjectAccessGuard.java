package com.scholarmba.ai.project.security;

import com.scholarmba.ai.robot.preview.PreviewException;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Applies the existing actor and project permission model to project-scoped read operations. */
@Component
public class ProjectAccessGuard {
    private final CurrentActorProvider actors;
    private final ProjectAuthorizationService permissions;

    public ProjectAccessGuard(CurrentActorProvider actors, ProjectAuthorizationService permissions) {
        this.actors = actors;
        this.permissions = permissions;
    }

    public void requireAccess(UUID projectId) {
        if (projectId == null) throw new PreviewException(400, "PROJECT_ID_REQUIRED");
        ActorIdentity actor = actors.currentActor();
        permissions.require(actor, projectId, ProjectAuthorizationService.Permission.PROJECT_ACCESS);
    }
}
