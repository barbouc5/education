package com.scholarmba.ai.project.security;

import java.util.UUID;

public interface ProjectAuthorizationService {
    enum Permission { PROJECT_ACCESS, CREATE_DRAFT, VALIDATE_SCENARIO, PREPARE_ROBOT_SOURCE, PUBLISH_SCENARIO, EXECUTE_SCENARIO }
    void require(ActorIdentity actor, UUID projectId, Permission permission);
}
