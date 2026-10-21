package com.scholarmba.robotrunner.service;

public class ExecutionCapacityException extends RuntimeException {
    public ExecutionCapacityException() {
        super("Capacite d execution atteinte");
    }
}
