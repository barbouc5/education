package com.scholarmba.ai.robot.execution.model;

public class InvalidRobotExecutionException extends RuntimeException {
    private final Integer runnerStatus;
    private final String runnerCode;

    public InvalidRobotExecutionException() {
        super("Requete d execution Robot invalide");
        this.runnerStatus = null;
        this.runnerCode = null;
    }

    public InvalidRobotExecutionException(int runnerStatus, String runnerCode) {
        super("Le Runner a refuse la requete d execution" +
                (runnerCode == null ? "" : " (" + runnerCode + ")"));
        this.runnerStatus = runnerStatus;
        this.runnerCode = runnerCode;
    }

    public Integer runnerStatus() { return runnerStatus; }
    public String runnerCode() { return runnerCode; }
}
