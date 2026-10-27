package com.scholarmba.robotrunner.service;

public class VerifiedBundleException extends RuntimeException {
    private final String stage;
    private final String reasonCode;

    public VerifiedBundleException(String message) { this("bundle", "BUNDLE_REJECTED", message, null); }
    public VerifiedBundleException(String message, Throwable cause) { this("bundle", "BUNDLE_REJECTED", message, cause); }
    public VerifiedBundleException(String stage, String reasonCode, String message) {
        this(stage, reasonCode, message, null);
    }
    public VerifiedBundleException(String stage, String reasonCode, String message, Throwable cause) {
        super(message, cause);
        this.stage = stage;
        this.reasonCode = reasonCode;
    }

    public String stage() { return stage; }
    public String reasonCode() { return reasonCode; }
}
