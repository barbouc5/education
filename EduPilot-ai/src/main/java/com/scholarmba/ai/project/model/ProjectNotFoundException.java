package com.scholarmba.ai.project.model;

public class ProjectNotFoundException extends RuntimeException {
    public ProjectNotFoundException() {
        super("Projet ou environnement introuvable");
    }
}
