package com.scholarmba.ai.robot.scenario.service;

public class RobotScenarioManagementException extends RuntimeException {
    private final String code;
    public RobotScenarioManagementException(String code, String message) { super(message); this.code = code; }
    public String code() { return code; }
}
