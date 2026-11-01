package com.scholarmba.ai.project.security;

import org.springframework.stereotype.Service;
import java.util.UUID;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission;

/** Opt-in extension of the existing local authorization adapter, not a second permission resolver. */
@Service
public class LocalProjectPermissionService {
    private final LocalDraftSecurity security;
    private final ProjectActorPermissionRepository grants;
    private final CurrentActorProvider actors;
    private final ProjectAuthorizationService authorization;
    private final boolean shared;
    @org.springframework.beans.factory.annotation.Autowired
    public LocalProjectPermissionService(LocalDraftSecurity security, ProjectActorPermissionRepository grants,
            CurrentActorProvider actors, ProjectAuthorizationService authorization, org.springframework.core.env.Environment env) {
        this.security = security; this.grants = grants; this.actors = actors; this.authorization = authorization;
        this.shared = env.getProperty("edupilot.security.shared.required", Boolean.class, false);
    }
    public LocalProjectPermissionService(LocalDraftSecurity security, ProjectActorPermissionRepository grants) {
        this.security = security; this.grants = grants; this.actors = security; this.authorization = security; this.shared = false;
    }
    public boolean enabled() { return shared || security.creatorGrantsEnabled(); }
    public void beforeCreation() {
        if (shared && !authorization.allowsProjectCreation(actors.currentActor()))
            throw new com.scholarmba.ai.robot.preview.PreviewException(403, "PROJECT_PERMISSION_DENIED");
        if (security.creatorGrantsEnabled()) { security.currentActor(); security.creatorPermissions(); }
    }
    public void created(UUID project) {
        if (security.creatorGrantsEnabled()) grants.grant(security.currentActor(), project, security.creatorPermissions(),
                "PROJECT_CREATION", "server:" + security.currentActor().id(), "Project created by current local identity");
    }
    public void require(UUID project, Permission permission) {
        if (!enabled()) return;
        var actor = actors.currentActor();
        authorization.require(actor, project, Permission.PROJECT_ACCESS);
        if (permission != Permission.PROJECT_ACCESS) authorization.require(actor, project, permission);
    }
    public boolean canAccess(UUID project) {
        if (!enabled()) return true;
        try { require(project, Permission.PROJECT_ACCESS); return true; }
        catch (com.scholarmba.ai.robot.preview.PreviewException denied) {
            if (denied.status() == 403) return false;
            throw denied;
        }
    }
}
