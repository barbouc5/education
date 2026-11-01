package com.scholarmba.ai.project.model;

public class ProjectTestEngineException extends RuntimeException {
    private final boolean immutable;
    public ProjectTestEngineException(boolean immutable) {
        super(immutable ? "Le moteur de tests ne peut pas être modifié après la création du projet."
                : "Ce moteur de tests est indisponible ou non pris en charge. Rechargez la liste des moteurs disponibles.");
        this.immutable = immutable;
    }
    public int status() { return immutable ? 409 : 400; }
    public String code() { return immutable ? "PROJECT_TEST_ENGINE_IMMUTABLE" : "PROJECT_TEST_ENGINE_UNSUPPORTED"; }
}
