package com.scholarmba.ai.project.security;

import java.util.UUID;

public interface ProjectAuthorizationService {
    enum Permission { PROJECT_ACCESS, CREATE_DRAFT, VALIDATE_SCENARIO, PREPARE_ROBOT_SOURCE, PUBLISH_SCENARIO, EXECUTE_SCENARIO }
    void require(ActorIdentity actor, UUID projectId, Permission permission);
    /** Additional administrative capabilities must be explicitly granted by a future shared adapter. */
    default boolean allowsOperation(ActorIdentity actor, UUID projectId, String operation) { return false; }
    default boolean allowsProjectCreation(ActorIdentity actor) { return false; }
}
