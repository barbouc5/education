package com.scholarmba.ai.robot.execution.model;

public class RobotRunnerUnavailableException extends RuntimeException {
    public RobotRunnerUnavailableException(String message) {
        super(message);
    }

    public RobotRunnerUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
