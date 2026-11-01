package com.scholarmba.ai.project.controller;

import com.scholarmba.ai.project.model.ProjectConfigurationException;
import com.scholarmba.ai.project.model.ProjectConflictException;
import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.project.model.ProjectRevisionConflictException;
import com.scholarmba.ai.robot.preview.PreviewException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.validation.FieldError;

import java.util.Map;

@RestControllerAdvice(assignableTypes = TestProjectController.class)
public class TestProjectExceptionHandler {
    @ExceptionHandler(PreviewException.class)
    ResponseEntity<Map<String, String>> access(PreviewException exception) {
        return ResponseEntity.status(exception.status()).body(Map.of("code", exception.code(), "message", exception.code()));
    }
    @ExceptionHandler(com.scholarmba.ai.project.model.ProjectTestEngineException.class)
    ResponseEntity<Map<String, String>> engine(com.scholarmba.ai.project.model.ProjectTestEngineException exception) {
        return error(HttpStatus.valueOf(exception.status()), exception.code(), exception.getMessage(), "testEngine");
    }
    @ExceptionHandler(ProjectNotFoundException.class)
    ResponseEntity<Map<String, String>> notFound() {
        return error(HttpStatus.NOT_FOUND, "PROJECT_CONTEXT_NOT_FOUND", "Projet ou environnement introuvable");
    }

    @ExceptionHandler(ProjectRevisionConflictException.class)
    ResponseEntity<Map<String, String>> staleProject(ProjectRevisionConflictException exception) {
        return error(HttpStatus.CONFLICT, "PROJECT_REVISION_CONFLICT", exception.getMessage());
    }

    @ExceptionHandler(ProjectConfigurationException.class)
    ResponseEntity<Map<String, String>> invalidConfiguration(ProjectConfigurationException exception) {
        return error(HttpStatus.CONFLICT, "PROJECT_CONFIGURATION_INVALID", exception.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<Map<String, String>> invalidData(MethodArgumentNotValidException exception) {
        FieldError fieldError = exception.getBindingResult().getFieldErrors().stream().findFirst().orElse(null);
        String field = fieldError == null ? null : fieldError.getField();
        String message = fieldError == null ? "Données du projet invalides" : fieldError.getDefaultMessage();
        return error(HttpStatus.BAD_REQUEST, "PROJECT_DATA_INVALID", message, field);
    }

    @ExceptionHandler(ProjectConflictException.class)
    ResponseEntity<Map<String, String>> conflict(ProjectConflictException exception) {
        return error(HttpStatus.CONFLICT, "PROJECT_TECHNICAL_KEY_CONFLICT", exception.getMessage());
    }

    private ResponseEntity<Map<String, String>> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(Map.of("code", code, "message", message));
    }

    private ResponseEntity<Map<String, String>> error(HttpStatus status, String code, String message, String field) {
        if (field == null) return error(status, code, message);
        return ResponseEntity.status(status).body(Map.of("code", code, "message", message, "field", field));
    }
}
