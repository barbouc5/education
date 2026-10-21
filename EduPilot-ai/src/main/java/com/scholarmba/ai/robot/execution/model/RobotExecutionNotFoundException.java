package com.scholarmba.ai.robot.execution.model;

public class RobotExecutionNotFoundException extends RuntimeException {
    public RobotExecutionNotFoundException() {
        super("Execution Robot introuvable");
    }
}
