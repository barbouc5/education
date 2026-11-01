package com.scholarmba.ai.project.security;

import com.scholarmba.ai.robot.preview.PreviewException;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import java.util.*;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.*;

/** Request-time projection of the existing identity and project authorization adapters. No credential storage. */
@Service
public class EduPilotSecurityContext {
    public enum Action {
        PROJECT_READ(PROJECT_ACCESS, null), SCENARIO_CREATE(CREATE_DRAFT, null),
        SCENARIO_UPDATE(CREATE_DRAFT, "MANAGE_PROJECT"), SCENARIO_DELETE(CREATE_DRAFT, "DELETE_DRAFT"),
        SCENARIO_ARCHIVE(CREATE_DRAFT, "ARCHIVE_SCENARIO"), SCENARIO_VALIDATE(VALIDATE_SCENARIO, null),
        SCENARIO_PREPARE(PREPARE_ROBOT_SOURCE, "PREPARE_ROBOT_SOURCE"),
        SCENARIO_PUBLISH(PUBLISH_SCENARIO, "PUBLISH_SCENARIO"), TEST_EXECUTE(EXECUTE_SCENARIO, "EXECUTE_SCENARIO"),
        TEST_RESULT_READ(PROJECT_ACCESS, null), CATALOG_READ(PROJECT_ACCESS, null),
        CATALOG_MANAGE(PROJECT_ACCESS, "MANAGE_CATALOG"), PROJECT_MANAGE(CREATE_DRAFT, "MANAGE_PROJECT");
        final ProjectAuthorizationService.Permission permission;
        final String operation;
        Action(ProjectAuthorizationService.Permission permission, String operation) {
            this.permission = permission; this.operation = operation;
        }
    }
    public record View(UUID userId, String authenticationMode, UUID projectId, Set<String> roles,
                       Set<ProjectAuthorizationService.Permission> permissions, Set<Action> actions,
                       boolean canCreateProject) {}
    private final CurrentActorProvider actors;
    private final ProjectAuthorizationService authorization;
    private final LocalOperationAuthorization local;
    private final boolean shared;
    public EduPilotSecurityContext(CurrentActorProvider actors, ProjectAuthorizationService authorization,
                                   LocalOperationAuthorization local, Environment env) {
        this.actors = actors; this.authorization = authorization; this.local = local;
        shared = env.getProperty("edupilot.security.shared.required", Boolean.class, false);
    }
    public boolean shared() { return shared; }
    public boolean enforced() { return shared || local.active(); }
    public ActorIdentity actor() {
        var actor = actors.currentActor();
        if (actor == null || shared && actor.origin() != ActorIdentity.Origin.AUTHENTICATED)
            throw new PreviewException(401, "AUTHENTICATED_IDENTITY_REQUIRED");
        return actor;
    }
    public void require(UUID project, Action action) { require(actor(), project, action); }
    private void require(ActorIdentity actor, UUID project, Action action) {
        if (project == null) throw new PreviewException(400, "PROJECT_ID_REQUIRED");
        authorization.require(actor, project, PROJECT_ACCESS);
        if (action.permission != PROJECT_ACCESS) authorization.require(actor, project, action.permission);
        if (action.operation != null && !(actor.origin() == ActorIdentity.Origin.SIMULATED
                ? local.allows(action.operation) : authorization.allowsOperation(actor, project, action.operation)))
            throw new PreviewException(403, "PROJECT_PERMISSION_DENIED");
    }
    public void requireProjectCreation() {
        var actor = actor();
        if (!(actor.origin() == ActorIdentity.Origin.SIMULATED ? local.canCreateProject()
                : authorization.allowsProjectCreation(actor))) throw new PreviewException(403, "PROJECT_PERMISSION_DENIED");
    }
    public View view(UUID project) {
        var actor = actor();
        var permissions = EnumSet.noneOf(ProjectAuthorizationService.Permission.class);
        var actions = EnumSet.noneOf(Action.class);
        if (project != null) {
            authorization.require(actor, project, PROJECT_ACCESS);
            for (var permission : ProjectAuthorizationService.Permission.values()) {
                try { authorization.require(actor, project, permission); permissions.add(permission); }
                catch (PreviewException denied) { if (denied.status() != 403) throw denied; }
            }
            for (var action : Action.values()) {
                try { require(actor, project, action); actions.add(action); }
                catch (PreviewException denied) { if (denied.status() != 403) throw denied; }
            }
        }
        boolean create = actor.origin() == ActorIdentity.Origin.SIMULATED ? local.canCreateProject()
                : authorization.allowsProjectCreation(actor);
        return new View(actor.id(), actor.origin() == ActorIdentity.Origin.SIMULATED ? "LOCAL" : "SHARED",
                project, Set.copyOf(actors.roles(actor)), Set.copyOf(permissions), Set.copyOf(actions), create);
    }
}
