package com.scholarmba.ai.project.model;

/** Stable persisted identifiers. Add an engine only once its full lifecycle is supported. */
public enum TestEngine {
    ROBOT_FRAMEWORK;

    public static TestEngine forCreation(String value) {
        if (value == null) return ROBOT_FRAMEWORK; // compatibility with existing REST clients
        if (ROBOT_FRAMEWORK.name().equals(value)) return ROBOT_FRAMEWORK;
        throw new ProjectTestEngineException(false);
    }
}
