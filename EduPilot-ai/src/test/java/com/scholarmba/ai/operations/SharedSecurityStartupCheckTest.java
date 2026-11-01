package com.scholarmba.ai.operations;

import com.scholarmba.ai.project.security.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SharedSecurityStartupCheckTest {
    @Test void disabledLocalAdapterCannotAdvertiseSharedReadiness() {
        var local = new LocalDraftSecurity(new MockEnvironment());
        assertThatThrownBy(() -> new SharedSecurityStartupCheck(local, local).run(null))
                .isInstanceOf(IllegalStateException.class).hasMessageStartingWith("SHARED_IDENTITY_PROVIDER_REQUIRED");
    }
    @Test void bothIdentityAndPermissionAdaptersMustBeReplaced() {
        var local = new LocalDraftSecurity(new MockEnvironment());
        assertThatThrownBy(() -> new SharedSecurityStartupCheck(mock(CurrentActorProvider.class), local).run(null))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SharedSecurityStartupCheck(local, mock(ProjectAuthorizationService.class)).run(null))
                .isInstanceOf(IllegalStateException.class);
    }
}
