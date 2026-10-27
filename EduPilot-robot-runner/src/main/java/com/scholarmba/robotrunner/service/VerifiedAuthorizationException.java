package com.scholarmba.robotrunner.service;

public class VerifiedAuthorizationException extends RuntimeException {
    private final boolean replay;

    public VerifiedAuthorizationException(String message, boolean replay) {
        super(message);
        this.replay = replay;
    }

    public boolean replay() { return replay; }
}
