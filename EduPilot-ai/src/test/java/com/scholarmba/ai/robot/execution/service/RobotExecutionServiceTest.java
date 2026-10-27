package com.scholarmba.ai.robot.execution.service;

import com.scholarmba.ai.robot.execution.client.RobotRunnerClient;
import com.scholarmba.ai.robot.execution.model.InvalidRobotExecutionException;
import com.scholarmba.ai.robot.scenario.persistence.RobotScenarioPersistenceRepository;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class RobotExecutionServiceTest {
    @Test
    void reservedDeterministicReferenceCannotBypassUsingNullOrDifferentProject() {
        RobotRunnerClient runner = mock(RobotRunnerClient.class);
        RobotScenarioPersistenceRepository scenarios = mock(RobotScenarioPersistenceRepository.class);
        var service = new RobotExecutionService(runner, scenarios);
        String reference = "scenario-" + "a".repeat(32) + ".robot";
        assertThatThrownBy(() -> service.start(null, reference, "http://web"))
                .isInstanceOf(InvalidRobotExecutionException.class);
        assertThatThrownBy(() -> service.start(UUID.randomUUID(), reference, "http://web"))
                .isInstanceOf(InvalidRobotExecutionException.class);
        verifyNoInteractions(runner);
    }
    @Test
    void refusesDeterministicPublishedReferenceOnHistoricalEndpoint() {
        RobotRunnerClient runner = mock(RobotRunnerClient.class);
        RobotScenarioPersistenceRepository scenarios = mock(RobotScenarioPersistenceRepository.class);
        UUID project = UUID.randomUUID();
        when(scenarios.isPublishedDeterministicSuiteReference(project, "scenario.robot")).thenReturn(true);
        var service = new RobotExecutionService(runner, scenarios);

        assertThatThrownBy(() -> service.start(project, "scenario.robot", "http://web"))
                .isInstanceOf(InvalidRobotExecutionException.class);
        verifyNoInteractions(runner);
    }

    @Test
    void preservesHistoricalExecution() {
        RobotRunnerClient runner = mock(RobotRunnerClient.class);
        RobotScenarioPersistenceRepository scenarios = mock(RobotScenarioPersistenceRepository.class);
        UUID project = UUID.randomUUID();
        var service = new RobotExecutionService(runner, scenarios);
        service.start(project, "legacy.robot", "http://web");
        verify(runner).start("legacy.robot", "http://web");
    }
}
