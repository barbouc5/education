package com.scholarmba.ai.robot.scenario.controller;

import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.robot.exception.InvalidRobotPlanException;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import com.scholarmba.ai.robot.scenario.service.RobotScenarioManagementException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import java.util.Map;

@RestControllerAdvice(assignableTypes = RobotScenarioManagementController.class)
public class RobotScenarioManagementExceptionHandler {
    @ExceptionHandler(com.scholarmba.ai.robot.preview.PreviewException.class)
    ResponseEntity<Map<String,String>> publication(com.scholarmba.ai.robot.preview.PreviewException e) {
        return ResponseEntity.status(e.status()).body(Map.of("code", e.code(), "message", "Publication refusee ou a reprendre"));
    }
    @ExceptionHandler(ProjectNotFoundException.class) ResponseEntity<Map<String,String>> project() { return error(HttpStatus.NOT_FOUND, "PROJECT_CONTEXT_NOT_FOUND", "Projet introuvable"); }
    @ExceptionHandler({RobotScenarioManagementException.class}) ResponseEntity<Map<String,String>> scenario(RobotScenarioManagementException e) {
        HttpStatus status = e.code().endsWith("NOT_FOUND") ? HttpStatus.NOT_FOUND : e.code().contains("CONFLICT") || e.code().contains("STALE") || e.code().contains("ARCHIVED") ? HttpStatus.CONFLICT : HttpStatus.UNPROCESSABLE_ENTITY;
        return error(status, e.code(), e.getMessage());
    }
    @ExceptionHandler({InvalidRobotPlanException.class, MethodArgumentNotValidException.class}) ResponseEntity<Map<String,String>> invalid() { return error(HttpStatus.BAD_REQUEST, "SCENARIO_DATA_INVALID", "Données de scénario invalides"); }
    @ExceptionHandler(ProjectRobotCatalogUnavailableException.class)
    ResponseEntity<Map<String,String>> catalog(ProjectRobotCatalogUnavailableException exception) {
        java.util.LinkedHashMap<String, String> body = new java.util.LinkedHashMap<>();
        body.put("code", "PROJECT_ROBOT_CATALOG_UNAVAILABLE");
        body.put("message", "Catalogue Robot indisponible");
        if (exception.catalogEligibilityStatus() != null)
            body.put("catalogEligibilityStatus", exception.catalogEligibilityStatus());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.copyOf(body));
    }
    @ExceptionHandler(DataIntegrityViolationException.class) ResponseEntity<Map<String,String>> integrity() { return error(HttpStatus.CONFLICT, "SCENARIO_CONFLICT", "Conflit de persistance du scénario"); }
    private ResponseEntity<Map<String,String>> error(HttpStatus s, String c, String m) { return ResponseEntity.status(s).body(Map.of("code",c,"message",m)); }
}
