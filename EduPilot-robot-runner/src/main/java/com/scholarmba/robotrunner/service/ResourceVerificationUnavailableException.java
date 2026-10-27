package com.scholarmba.robotrunner.service;

public class ResourceVerificationUnavailableException extends RuntimeException {
    private final String stage;
    private final String reason;
    private final Integer dockerExitCode;

    public ResourceVerificationUnavailableException(String message) {
        this("physical_verification", "verification_unavailable", message, null, null);
    }

    public ResourceVerificationUnavailableException(String message, Throwable cause) {
        this("physical_verification", "verification_unavailable", message, cause, null);
    }

    public ResourceVerificationUnavailableException(String stage, String reason, String message) {
        this(stage, reason, message, null, null);
    }

    public ResourceVerificationUnavailableException(String stage, String reason, String message,
                                                     Throwable cause, Integer dockerExitCode) {
        super(message, cause);
        this.stage = stage;
        this.reason = reason;
        this.dockerExitCode = dockerExitCode;
    }

    public String stage() { return stage; }
    public String reason() { return reason; }
    public Integer dockerExitCode() { return dockerExitCode; }
}
