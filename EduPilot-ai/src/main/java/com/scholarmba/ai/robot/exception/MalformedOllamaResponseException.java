package com.scholarmba.ai.robot.exception;

public class MalformedOllamaResponseException extends RuntimeException {

    public MalformedOllamaResponseException(String message) {
        super(message);
    }

    public MalformedOllamaResponseException(String message, Throwable cause) {
        super(message, cause);
    }
}
