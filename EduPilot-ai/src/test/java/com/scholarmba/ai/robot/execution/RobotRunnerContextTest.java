package com.scholarmba.ai.robot.execution;

import com.scholarmba.ai.AiApplication;
import com.scholarmba.ai.ollama.RestTemplateOllamaClient;
import com.scholarmba.ai.robot.execution.client.RestTemplateRobotRunnerClient;
import com.scholarmba.ai.robot.specification.TestSpecificationAnalysisService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = AiApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.datasource.url=jdbc:postgresql://127.0.0.1:1/context-test",
                "spring.datasource.username=context-test",
                "spring.datasource.password=context-test",
                "spring.flyway.enabled=false",
                "edupilot.robot.runner-token=context-test-token"
        }
)
class RobotRunnerContextTest {

    @Autowired
    private RestTemplateRobotRunnerClient robotRunnerClient;

    @Autowired
    private TestSpecificationAnalysisService testSpecificationAnalysisService;

    @Autowired
    private RestTemplateOllamaClient restTemplateOllamaClient;

    @Test
    void loadsRobotRunnerClientWithItsInjectionConstructor() {
        assertThat(robotRunnerClient).isNotNull();
        assertThat(testSpecificationAnalysisService).isNotNull();
        assertThat(restTemplateOllamaClient).isNotNull();
    }
}
