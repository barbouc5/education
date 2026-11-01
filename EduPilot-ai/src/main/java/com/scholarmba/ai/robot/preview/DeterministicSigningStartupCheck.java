package com.scholarmba.ai.robot.preview;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Deployment opt-in: fail before readiness rather than on the first user's preview. */
@Component
@ConditionalOnProperty(name = "edupilot.robot.deterministic-preview.required", havingValue = "true")
public class DeterministicSigningStartupCheck implements ApplicationRunner {
    private final DeterministicPreviewCodec codec;
    public DeterministicSigningStartupCheck(DeterministicPreviewCodec codec) { this.codec = codec; }
    @Override public void run(ApplicationArguments arguments) {
        try {
            if (!codec.keyId().matches("[A-Za-z0-9._-]{1,64}")) throw new IllegalStateException();
            codec.authenticate(java.util.Map.of("control", "startup"));
        } catch (RuntimeException unavailable) {
            // Do not include configuration values or a nested binding exception in the diagnostic.
            throw new IllegalStateException("D6_SIGNING_CONFIGURATION_INVALID: restore the persistent key and its stable identifier");
        }
    }
}
