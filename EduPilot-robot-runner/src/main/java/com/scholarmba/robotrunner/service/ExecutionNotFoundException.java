package com.scholarmba.robotrunner.service;

public class ExecutionNotFoundException extends RuntimeException {
    public ExecutionNotFoundException() {
        super("Execution introuvable");
    }
}
