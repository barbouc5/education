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
    @ExceptionHandler(ProjectNotFoundException.class) ResponseEntity<Map<String,String>> project() { return error(HttpStatus.NOT_FOUND, "PROJECT_CONTEXT_NOT_FOUND", "Projet introuvable"); }
    @ExceptionHandler({RobotScenarioManagementException.class}) ResponseEntity<Map<String,String>> scenario(RobotScenarioManagementException e) {
        HttpStatus status = e.code().endsWith("NOT_FOUND") ? HttpStatus.NOT_FOUND : e.code().contains("CONFLICT") || e.code().contains("STALE") || e.code().contains("ARCHIVED") ? HttpStatus.CONFLICT : HttpStatus.UNPROCESSABLE_ENTITY;
        return error(status, e.code(), e.getMessage());
    }
    @ExceptionHandler({InvalidRobotPlanException.class, MethodArgumentNotValidException.class}) ResponseEntity<Map<String,String>> invalid() { return error(HttpStatus.BAD_REQUEST, "SCENARIO_DATA_INVALID", "Données de scénario invalides"); }
    @ExceptionHandler(ProjectRobotCatalogUnavailableException.class) ResponseEntity<Map<String,String>> catalog() { return error(HttpStatus.CONFLICT, "PROJECT_ROBOT_CATALOG_UNAVAILABLE", "Catalogue Robot indisponible"); }
    @ExceptionHandler(DataIntegrityViolationException.class) ResponseEntity<Map<String,String>> integrity() { return error(HttpStatus.CONFLICT, "SCENARIO_CONFLICT", "Conflit de persistance du scénario"); }
    private ResponseEntity<Map<String,String>> error(HttpStatus s, String c, String m) { return ResponseEntity.status(s).body(Map.of("code",c,"message",m)); }
}
