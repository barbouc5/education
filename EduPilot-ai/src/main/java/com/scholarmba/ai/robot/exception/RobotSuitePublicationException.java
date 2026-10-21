package com.scholarmba.ai.robot.exception;

public class RobotSuitePublicationException extends RuntimeException {
    public RobotSuitePublicationException(String message) {
        super(message);
    }

    public RobotSuitePublicationException(String message, Throwable cause) {
        super(message, cause);
    }
}
