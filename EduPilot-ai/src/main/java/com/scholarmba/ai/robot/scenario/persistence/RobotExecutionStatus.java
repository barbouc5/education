package com.scholarmba.ai.robot.scenario.persistence;

public enum RobotExecutionStatus {
    STARTING, QUEUED, RUNNING, PASSED, FAILED, ERROR, TIMED_OUT, UNKNOWN;

    public boolean canTransitionTo(RobotExecutionStatus target) {
        if (this == target) return true; // idempotent Runner callback
        return switch (this) {
            case STARTING -> target == QUEUED || target == ERROR || target == UNKNOWN;
            // A polling client can legitimately observe a completed Runner execution before it
            // has ever observed its short-lived RUNNING state.
            case QUEUED -> target == RUNNING || target == PASSED || target == FAILED
                    || target == ERROR || target == TIMED_OUT || target == UNKNOWN;
            case RUNNING -> target == PASSED || target == FAILED || target == ERROR || target == TIMED_OUT || target == UNKNOWN;
            case PASSED, FAILED, ERROR, TIMED_OUT, UNKNOWN -> false;
        };
    }

    public boolean terminal() {
        return this == PASSED || this == FAILED || this == ERROR || this == TIMED_OUT || this == UNKNOWN;
    }
}
