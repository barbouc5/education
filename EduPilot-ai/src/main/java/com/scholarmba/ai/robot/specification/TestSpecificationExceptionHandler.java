package com.scholarmba.ai.robot.specification;

import com.scholarmba.ai.robot.dto.RobotScenarioErrorResponse;
import com.scholarmba.ai.robot.exception.MalformedOllamaResponseException;
import com.scholarmba.ai.robot.exception.OllamaUnavailableException;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = TestSpecificationController.class)
public class TestSpecificationExceptionHandler {
    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<RobotScenarioErrorResponse> invalid() { return error(HttpStatus.BAD_REQUEST, "INVALID_BUSINESS_REQUEST", "La demande métier est invalide"); }
    @ExceptionHandler(ProjectRobotCatalogUnavailableException.class)
    ResponseEntity<RobotScenarioErrorResponse> catalog(ProjectRobotCatalogUnavailableException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new RobotScenarioErrorResponse(
                "PROJECT_ROBOT_CATALOG_UNAVAILABLE", "Le catalogue Robot du projet est indisponible",
                exception.catalogEligibilityStatus()));
    }
    @ExceptionHandler(MalformedOllamaResponseException.class)
    ResponseEntity<RobotScenarioErrorResponse> malformed() { return error(HttpStatus.BAD_GATEWAY, "AI_RESPONSE_INVALID", "La réponse IA ne respecte pas le contrat de spécification"); }
    @ExceptionHandler(OllamaUnavailableException.class)
    ResponseEntity<RobotScenarioErrorResponse> unavailable() { return error(HttpStatus.BAD_GATEWAY, "AI_SERVICE_UNAVAILABLE", "Le service IA est indisponible"); }
    private ResponseEntity<RobotScenarioErrorResponse> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(new RobotScenarioErrorResponse(code, message));
    }
}
