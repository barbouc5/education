package com.scholarmba.ai.project.model;

public class ProjectRevisionConflictException extends RuntimeException {
    public ProjectRevisionConflictException() {
        super("Projet modifié concurremment : rechargez le projet avant de sauvegarder");
    }
}
