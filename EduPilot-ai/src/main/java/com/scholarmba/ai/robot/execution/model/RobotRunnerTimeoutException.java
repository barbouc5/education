package com.scholarmba.ai.robot.execution.model;

public class RobotRunnerTimeoutException extends RobotRunnerUnavailableException {
    public RobotRunnerTimeoutException(Throwable cause) {
        super("Delai de communication avec le Runner depasse", cause);
    }
}
