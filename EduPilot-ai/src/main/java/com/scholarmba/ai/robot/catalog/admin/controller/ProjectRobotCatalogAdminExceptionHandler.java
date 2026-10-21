package com.scholarmba.ai.robot.catalog.admin.controller;

import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.robot.catalog.admin.model.RobotCatalogItemNotFoundException;
import com.scholarmba.ai.robot.catalog.admin.model.RobotCatalogAdminException;
import com.scholarmba.ai.robot.catalog.certification.CertificationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;
import java.util.LinkedHashMap;

@RestControllerAdvice(assignableTypes = ProjectRobotCatalogAdminController.class)
public class ProjectRobotCatalogAdminExceptionHandler {
    @ExceptionHandler(ProjectNotFoundException.class)
    ResponseEntity<Map<String, String>> projectNotFound() {
        return error("PROJECT_NOT_FOUND", "Projet introuvable");
    }

    @ExceptionHandler(RobotCatalogItemNotFoundException.class)
    ResponseEntity<Map<String, String>> itemNotFound() {
        return error("ROBOT_KEYWORD_NOT_FOUND", "Mot-cle Robot introuvable pour ce projet");
    }

    @ExceptionHandler(RobotCatalogAdminException.class)
    ResponseEntity<Map<String, Object>> adminError(RobotCatalogAdminException exception) {
        HttpStatus status = exception.code().equals("CATALOG_VALIDATION_FAILED")
                || exception.code().equals("RESOURCE_PHYSICAL_VERIFICATION_REQUIRED")
                ? HttpStatus.UNPROCESSABLE_ENTITY
                : exception.code().endsWith("_INVALID") || exception.code().endsWith("_REQUIRED")
                ? HttpStatus.BAD_REQUEST : HttpStatus.CONFLICT;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", exception.code());
        body.put("message", exception.getMessage());
        if (!exception.dependencies().isEmpty()) body.put("dependencies", exception.dependencies());
        return ResponseEntity.status(status).body(body);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<Map<String, Object>> invalidRequest(MethodArgumentNotValidException exception) {
        String field = exception.getBindingResult().getFieldErrors().isEmpty() ? null
                : exception.getBindingResult().getFieldErrors().getFirst().getField();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", "CATALOG_DATA_INVALID");
        body.put("message", "Donnees du catalogue invalides");
        if (field != null) body.put("field", field);
        return ResponseEntity.badRequest().body(body);
    }

    @ExceptionHandler(CertificationException.class)
    ResponseEntity<Map<String, String>> certification(CertificationException exception) {
        HttpStatus status = exception.code.equals("CONFIGURATION_VERSION_CONFLICT") || exception.code.equals("CERTIFICATION_REPLAY") ? HttpStatus.CONFLICT
                : exception.code.equals("RUNNER_UNAVAILABLE") ? HttpStatus.BAD_GATEWAY : HttpStatus.UNPROCESSABLE_ENTITY;
        return ResponseEntity.status(status).body(Map.of("code", exception.code, "message", "Certification Robot refusee"));
    }

    private ResponseEntity<Map<String, String>> error(String code, String message) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("code", code, "message", message));
    }
}
