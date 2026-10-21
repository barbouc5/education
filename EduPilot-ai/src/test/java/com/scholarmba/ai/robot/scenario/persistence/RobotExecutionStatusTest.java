package com.scholarmba.ai.robot.scenario.persistence;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RobotExecutionStatusTest {
    @Test
    void permitsOnlyForwardLifecycleTransitionsAndIdempotentCallbacks() {
        assertThat(RobotExecutionStatus.QUEUED.canTransitionTo(RobotExecutionStatus.RUNNING)).isTrue();
        assertThat(RobotExecutionStatus.QUEUED.canTransitionTo(RobotExecutionStatus.PASSED)).isTrue();
        assertThat(RobotExecutionStatus.QUEUED.canTransitionTo(RobotExecutionStatus.FAILED)).isTrue();
        assertThat(RobotExecutionStatus.RUNNING.canTransitionTo(RobotExecutionStatus.PASSED)).isTrue();
        assertThat(RobotExecutionStatus.PASSED.canTransitionTo(RobotExecutionStatus.FAILED)).isFalse();
        assertThat(RobotExecutionStatus.QUEUED.canTransitionTo(RobotExecutionStatus.QUEUED)).isTrue();
    }
}
