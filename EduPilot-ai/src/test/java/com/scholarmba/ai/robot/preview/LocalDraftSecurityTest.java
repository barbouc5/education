package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.security.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.*;
import static org.assertj.core.api.Assertions.*;

class LocalDraftSecurityTest {
    MockEnvironment local() {
        var env = new MockEnvironment(); env.setActiveProfiles("local");
        return env.withProperty("edupilot.security.local-mock.enabled", "true")
                .withProperty("edupilot.security.local-mock.actor-id", ACTOR.id().toString())
                .withProperty("edupilot.security.local-mock.projects", PROJECT.toString())
                .withProperty("edupilot.security.local-mock.permissions", "PROJECT_ACCESS,CREATE_DRAFT");
    }
    @Test void disabledByDefault() { assertThatThrownBy(() -> new LocalDraftSecurity(new MockEnvironment()).currentActor()).hasMessage("DRAFT_SECURITY_UNAVAILABLE"); }
    @Test void publicationRequiresItsOwnExplicitLocalPermission() {
        var security = new LocalDraftSecurity(local());
        assertThatThrownBy(() -> security.require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.PUBLISH_SCENARIO)).hasMessage("PROJECT_PERMISSION_DENIED");
        var publisher = new LocalDraftSecurity(local().withProperty("edupilot.security.local-mock.permissions", "PROJECT_ACCESS,PUBLISH_SCENARIO"));
        publisher.require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.PUBLISH_SCENARIO);
        assertThatThrownBy(() -> publisher.require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.PREPARE_ROBOT_SOURCE)).hasMessage("PROJECT_PERMISSION_DENIED");
    }
    @Test void explicitPropertyRequiredEvenLocally() { var env = local().withProperty("edupilot.security.local-mock.enabled", "false"); assertThatThrownBy(() -> new LocalDraftSecurity(env).currentActor()).hasMessage("DRAFT_SECURITY_UNAVAILABLE"); }
    @Test void validLocalIdentityAndPermissions() {
        var security = new LocalDraftSecurity(local()); assertThat(security.currentActor()).isEqualTo(ACTOR);
        security.require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.CREATE_DRAFT);
    }
    @ParameterizedTest @ValueSource(strings = {"prod", "production", "staging", "dev", ""})
    void forbiddenOutsideLocal(String profile) { var env = local(); env.setActiveProfiles(profile.isEmpty() ? new String[0] : new String[]{profile}); assertThatThrownBy(() -> new LocalDraftSecurity(env)).isInstanceOf(IllegalStateException.class); }
    @Test void mixedProductionAndLocalRejected() { var env = local(); env.setActiveProfiles("local", "prod"); assertThatThrownBy(() -> new LocalDraftSecurity(env)).isInstanceOf(IllegalStateException.class); }
    @Test void permitsContainerBindingWithoutLoopbackServerAddress() {
        var env = local().withProperty("server.address", "0.0.0.0");
        assertThat(new LocalDraftSecurity(env).currentActor()).isEqualTo(ACTOR);
    }
    @Test void explicitProjectAndPermissions() {
        var security = new LocalDraftSecurity(local().withProperty("edupilot.security.local-mock.permissions", "PROJECT_ACCESS"));
        assertThatThrownBy(() -> security.require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.CREATE_DRAFT)).hasMessage("PROJECT_PERMISSION_DENIED");
        assertThatThrownBy(() -> security.require(ACTOR, java.util.UUID.randomUUID(), ProjectAuthorizationService.Permission.PROJECT_ACCESS)).hasMessage("PROJECT_PERMISSION_DENIED");
        assertThatThrownBy(() -> security.require(new ActorIdentity(java.util.UUID.randomUUID(), ActorIdentity.Origin.SIMULATED), PROJECT,
                ProjectAuthorizationService.Permission.PROJECT_ACCESS)).hasMessage("PROJECT_PERMISSION_DENIED");
    }
    @Test void draftPermissionDoesNotGrantBusinessValidationOrSourcePreparation() {
        var security = new LocalDraftSecurity(local());
        assertThatThrownBy(() -> security.require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.VALIDATE_SCENARIO)).hasMessage("PROJECT_PERMISSION_DENIED");
        assertThatThrownBy(() -> security.require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.PREPARE_ROBOT_SOURCE)).hasMessage("PROJECT_PERMISSION_DENIED");
    }
    @Test void validationPermissionIsExplicitAndDoesNotGrantPreparationPublicationOrExecution() {
        var security = new LocalDraftSecurity(local().withProperty("edupilot.security.local-mock.permissions", "PROJECT_ACCESS,VALIDATE_SCENARIO"));
        security.require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.VALIDATE_SCENARIO);
        assertThatThrownBy(() -> security.require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.PREPARE_ROBOT_SOURCE))
                .hasMessage("PROJECT_PERMISSION_DENIED");
        assertThatThrownBy(() -> security.require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.PUBLISH_SCENARIO))
                .hasMessage("PROJECT_PERMISSION_DENIED");
        assertThatThrownBy(() -> security.require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.EXECUTE_SCENARIO))
                .hasMessage("PROJECT_PERMISSION_DENIED");
        assertThatThrownBy(() -> security.require(ACTOR, java.util.UUID.randomUUID(), ProjectAuthorizationService.Permission.VALIDATE_SCENARIO))
                .hasMessage("PROJECT_PERMISSION_DENIED");
    }
    @Test void sourcePreparationPermissionIsExplicitAndDoesNotGrantPublicationOrExecution() {
        var security = new LocalDraftSecurity(local().withProperty("edupilot.security.local-mock.permissions",
                "PROJECT_ACCESS,VALIDATE_SCENARIO,PREPARE_ROBOT_SOURCE"));
        security.require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.PREPARE_ROBOT_SOURCE);
        assertThatThrownBy(() -> security.require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.PUBLISH_SCENARIO))
                .hasMessage("PROJECT_PERMISSION_DENIED");
        assertThatThrownBy(() -> security.require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.EXECUTE_SCENARIO))
                .hasMessage("PROJECT_PERMISSION_DENIED");
        assertThatThrownBy(() -> security.require(ACTOR, java.util.UUID.randomUUID(), ProjectAuthorizationService.Permission.PREPARE_ROBOT_SOURCE))
                .hasMessage("PROJECT_PERMISSION_DENIED");
    }
    @Test void emptyAllowlistRejected() { assertThatThrownBy(() -> new LocalDraftSecurity(local().withProperty("edupilot.security.local-mock.projects", ""))).isInstanceOf(IllegalStateException.class); }
}
