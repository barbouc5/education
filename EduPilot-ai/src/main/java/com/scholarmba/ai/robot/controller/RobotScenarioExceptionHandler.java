package com.scholarmba.ai.robot.controller;

import com.scholarmba.ai.robot.dto.RobotScenarioErrorResponse;
import com.scholarmba.ai.robot.exception.InvalidBusinessScenarioException;
import com.scholarmba.ai.robot.exception.MalformedOllamaResponseException;
import com.scholarmba.ai.robot.exception.OllamaUnavailableException;
import com.scholarmba.ai.robot.exception.RejectedRobotPlanException;
import com.scholarmba.ai.robot.exception.RobotSuitePublicationException;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import com.scholarmba.ai.project.model.ProjectConfigurationException;
import com.scholarmba.ai.project.model.ProjectNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = RobotScenarioController.class)
public class RobotScenarioExceptionHandler {

    @ExceptionHandler(InvalidBusinessScenarioException.class)
    ResponseEntity<RobotScenarioErrorResponse> handleInvalidScenario() {
        return error(HttpStatus.BAD_REQUEST, "INVALID_SCENARIO", "Le scenario fourni est invalide");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<RobotScenarioErrorResponse> handleUnreadableJson() {
        return error(HttpStatus.BAD_REQUEST, "INVALID_JSON", "Le corps JSON est invalide");
    }

    @ExceptionHandler(RejectedRobotPlanException.class)
    ResponseEntity<RobotScenarioErrorResponse> handleRejectedPlan() {
        return error(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "ROBOT_PLAN_REJECTED",
                "Le plan de test genere ne respecte pas les regles autorisees"
        );
    }

    @ExceptionHandler({ProjectConfigurationException.class, ProjectNotFoundException.class})
    ResponseEntity<RobotScenarioErrorResponse> handleProjectContext() {
        return error(HttpStatus.CONFLICT, "PROJECT_CONTEXT_INVALID",
                "Le projet ou l environnement selectionne n est pas disponible pour Robot Framework");
    }

    @ExceptionHandler(ProjectRobotCatalogUnavailableException.class)
    ResponseEntity<RobotScenarioErrorResponse> handleMissingCatalog(ProjectRobotCatalogUnavailableException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new RobotScenarioErrorResponse(
                "PROJECT_ROBOT_CATALOG_UNAVAILABLE",
                "Le catalogue Robot du projet est absent, inactif ou incomplet",
                exception.catalogEligibilityStatus()));
    }

    @ExceptionHandler(OllamaUnavailableException.class)
    ResponseEntity<RobotScenarioErrorResponse> handleOllamaUnavailable() {
        return error(
                HttpStatus.BAD_GATEWAY,
                "AI_SERVICE_UNAVAILABLE",
                "Le service de generation IA est temporairement indisponible"
        );
    }

    @ExceptionHandler(MalformedOllamaResponseException.class)
    ResponseEntity<RobotScenarioErrorResponse> handleMalformedOllamaResponse() {
        return error(
                HttpStatus.BAD_GATEWAY,
                "AI_RESPONSE_INVALID",
                "Le service de generation IA a retourne une reponse inexploitable"
        );
    }

    @ExceptionHandler(RobotSuitePublicationException.class)
    ResponseEntity<RobotScenarioErrorResponse> handlePublicationFailure() {
        return error(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "ROBOT_SUITE_PUBLICATION_FAILED",
                "Le scenario a ete genere mais ne peut pas etre publie pour execution"
        );
    }

    private ResponseEntity<RobotScenarioErrorResponse> error(
            HttpStatus status,
            String code,
            String message
    ) {
        return ResponseEntity.status(status).body(new RobotScenarioErrorResponse(code, message));
    }
}
