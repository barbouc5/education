package com.scholarmba.ai.robot.exception;

public class InvalidRobotPlanException extends IllegalArgumentException {

    public InvalidRobotPlanException(String message) {
        super(message);
    }

    public InvalidRobotPlanException(String message, Throwable cause) {
        super(message, cause);
    }
}
