package com.scholarmba.ai.robot.exception;

public class OllamaUnavailableException extends RuntimeException {
    public enum Category { TIMEOUT, CONNECTION, HTTP, TRANSPORT }
    private final Category category;

    public OllamaUnavailableException(String message, Throwable cause) {
        this(Category.TRANSPORT, message, cause);
    }

    public OllamaUnavailableException(Category category, String message, Throwable cause) {
        super(message, cause);
        this.category = category;
    }

    public Category category() { return category; }
}
