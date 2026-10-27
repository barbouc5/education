package com.scholarmba.ai.project.security;

import com.scholarmba.ai.robot.preview.PreviewException;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.eq;

class ProjectAccessGuardTest {
    private final UUID project = UUID.randomUUID();
    private final ActorIdentity actor = new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.SIMULATED);
    private final CurrentActorProvider actors = mock(CurrentActorProvider.class);
    private final ProjectAuthorizationService permissions = mock(ProjectAuthorizationService.class);
    private final ProjectAccessGuard guard = new ProjectAccessGuard(actors, permissions);

    @Test void authorizedActorUsesOnlyProjectAccessPermission() {
        when(actors.currentActor()).thenReturn(actor);
        assertThatCode(() -> guard.requireAccess(project)).doesNotThrowAnyException();
        verify(permissions).require(actor, project, ProjectAuthorizationService.Permission.PROJECT_ACCESS);
    }

    @Test void actorWithoutProjectAccessReceivesExistingForbiddenStatus() {
        when(actors.currentActor()).thenReturn(actor);
        doThrow(new PreviewException(403, "PROJECT_PERMISSION_DENIED")).when(permissions)
                .require(actor, project, ProjectAuthorizationService.Permission.PROJECT_ACCESS);
        assertThatThrownBy(() -> guard.requireAccess(project)).isInstanceOf(PreviewException.class)
                .satisfies(error -> org.assertj.core.api.Assertions.assertThat(((PreviewException) error).status()).isEqualTo(403));
    }

    @Test void missingOrInvalidIdentityFailsClosedUsingExistingSecurityStatus() {
        when(actors.currentActor()).thenThrow(new PreviewException(503, "DRAFT_SECURITY_UNAVAILABLE"));
        assertThatThrownBy(() -> guard.requireAccess(project)).isInstanceOf(PreviewException.class)
                .satisfies(error -> org.assertj.core.api.Assertions.assertThat(((PreviewException) error).status()).isEqualTo(503));
        verify(permissions, org.mockito.Mockito.never()).require(eq(actor), eq(project), eq(ProjectAuthorizationService.Permission.PROJECT_ACCESS));
    }
}
