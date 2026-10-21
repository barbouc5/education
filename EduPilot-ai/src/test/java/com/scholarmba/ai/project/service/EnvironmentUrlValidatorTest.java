package com.scholarmba.ai.project.service;

import com.scholarmba.ai.project.model.ProjectConfigurationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EnvironmentUrlValidatorTest {
    private final EnvironmentUrlValidator validator = new EnvironmentUrlValidator("web");

    @Test
    void acceptsDistinctBrowserAndAllowlistedRunnerUrls() {
        assertThat(validator.validateBrowserUrl("http://localhost:4200/"))
                .isEqualTo("http://localhost:4200");
        assertThat(validator.validateRunnerUrl("http://web/"))
                .isEqualTo("http://web");
    }

    @Test
    void rejectsRunnerLocalhostPrivateLiteralsCredentialsAndQueries() {
        for (String url : new String[]{
                "http://localhost:4200", "http://127.0.0.1", "http://10.0.0.2",
                "http://user:password@example.com", "http://example.com?target=internal"
        }) {
            assertThatThrownBy(() -> validator.validateRunnerUrl(url))
                    .isInstanceOf(ProjectConfigurationException.class);
        }
    }
}
