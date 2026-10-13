package com.scholarmba.ai.robot.exception;

public class RejectedRobotPlanException extends IllegalArgumentException {

    public RejectedRobotPlanException(String message, Throwable cause) {
        super(message, cause);
    }
}
