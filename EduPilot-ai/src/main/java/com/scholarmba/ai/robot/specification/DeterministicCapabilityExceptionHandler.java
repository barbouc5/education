package com.scholarmba.ai.robot.specification;

import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.robot.dto.RobotScenarioErrorResponse;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import com.scholarmba.ai.robot.preview.PreviewException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {DeterministicCapabilityController.class,
        com.scholarmba.ai.robot.catalog.admin.controller.DesignCatalogEligibilityController.class})
public class DeterministicCapabilityExceptionHandler {
    @ExceptionHandler(PreviewException.class)
    ResponseEntity<RobotScenarioErrorResponse> preview(PreviewException error) {
        return ResponseEntity.status(error.status())
                .body(new RobotScenarioErrorResponse(error.code(), "Lecture des capacités déterministes refusée"));
    }

    @ExceptionHandler(ProjectRobotCatalogUnavailableException.class)
    ResponseEntity<RobotScenarioErrorResponse> catalog(ProjectRobotCatalogUnavailableException error) {
        return ResponseEntity.status(409).body(new RobotScenarioErrorResponse("PROJECT_ROBOT_CATALOG_UNAVAILABLE",
                "Catalogue indisponible pour la conception", error.catalogEligibilityStatus()));
    }

    @ExceptionHandler(ProjectNotFoundException.class)
    ResponseEntity<RobotScenarioErrorResponse> project() {
        return ResponseEntity.status(404).body(new RobotScenarioErrorResponse("PROJECT_NOT_FOUND",
                "Projet introuvable"));
    }
}
