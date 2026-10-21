package com.scholarmba.ai.robot.execution.model;

public class InvalidRobotExecutionException extends RuntimeException {
    public InvalidRobotExecutionException() {
        super("Requete d execution Robot invalide");
    }
}
