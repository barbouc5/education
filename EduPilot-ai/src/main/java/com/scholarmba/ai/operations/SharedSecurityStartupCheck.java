package com.scholarmba.ai.operations;

import com.scholarmba.ai.project.security.CurrentActorProvider;
import com.scholarmba.ai.project.security.ProjectAuthorizationService;
import com.scholarmba.ai.project.security.LocalDraftSecurity;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** A shared rollout must not become Healthy with the disabled local identity adapter. */
@Component
@ConditionalOnProperty(name = "edupilot.security.shared.required", havingValue = "true")
public class SharedSecurityStartupCheck implements ApplicationRunner {
    private final CurrentActorProvider actors;
    private final ProjectAuthorizationService permissions;
    public SharedSecurityStartupCheck(CurrentActorProvider actors, ProjectAuthorizationService permissions) {
        this.actors = actors; this.permissions = permissions;
    }
    @Override public void run(ApplicationArguments arguments) {
        if (actors instanceof LocalDraftSecurity || permissions instanceof LocalDraftSecurity)
            throw new IllegalStateException("SHARED_IDENTITY_PROVIDER_REQUIRED: configure authenticated user identities and project permissions before shared deployment");
    }
}
