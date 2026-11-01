package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class DeterministicSigningStartupCheckTest {
    @Test void missingAndInvalidConfigurationsFailBeforeReadiness() {
        for (var values : new String[][] {{"", "x".repeat(64)}, {"stable-id", ""}, {"stable-id", "short"}, {"bad id", "x".repeat(64)}}) {
            var check = new DeterministicSigningStartupCheck(new DeterministicPreviewCodec(new ObjectMapper(), values[0], values[1]));
            assertThatThrownBy(() -> check.run(null)).isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith("D6_SIGNING_CONFIGURATION_INVALID");
        }
    }
    @Test void validPersistentConfigurationIsUnchangedAcrossRestarts() {
        var first = new DeterministicPreviewCodec(new ObjectMapper(), "stable-id", "synthetic-key-".repeat(4));
        new DeterministicSigningStartupCheck(first).run(null);
        var second = new DeterministicPreviewCodec(new ObjectMapper(), "stable-id", "synthetic-key-".repeat(4));
        new DeterministicSigningStartupCheck(second).run(null);
        assertThat(first.authenticate("preview")).isEqualTo(second.authenticate("preview"));
    }
}
