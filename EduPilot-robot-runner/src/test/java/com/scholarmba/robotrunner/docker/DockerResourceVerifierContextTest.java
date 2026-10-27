package com.scholarmba.robotrunner.docker;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

class DockerResourceVerifierContextTest {
    @Test void springUsesTheAutowiredProductionConstructorWhenATestConstructorAlsoExists() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(RobotRunnerProperties.class);
            context.registerBean(ObjectMapper.class);
            context.registerBean(DockerResourceVerifier.class);
            context.refresh();

            assertThat(context.getBean(DockerResourceVerifier.class)).isNotNull();
        }
    }
}
