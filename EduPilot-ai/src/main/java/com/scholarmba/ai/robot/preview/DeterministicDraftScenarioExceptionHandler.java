package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.robot.dto.RobotScenarioErrorResponse;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {DeterministicDraftScenarioController.class, DeterministicDraftVersionController.class})
public class DeterministicDraftScenarioExceptionHandler {
    @ExceptionHandler(PreviewException.class)
    ResponseEntity<RobotScenarioErrorResponse> preview(PreviewException error) {
        return ResponseEntity.status(error.status()).body(new RobotScenarioErrorResponse(error.code(),
                "Création du DRAFT déterministe refusée"));
    }

    @ExceptionHandler(ProjectRobotCatalogUnavailableException.class)
    ResponseEntity<RobotScenarioErrorResponse> catalog(ProjectRobotCatalogUnavailableException error) {
        return ResponseEntity.status(409).body(new RobotScenarioErrorResponse("PROJECT_ROBOT_CATALOG_UNAVAILABLE",
                "Catalogue indisponible pour la conception", error.catalogEligibilityStatus()));
    }

    @ExceptionHandler(ProjectNotFoundException.class)
    ResponseEntity<RobotScenarioErrorResponse> project() {
        return ResponseEntity.status(404).body(new RobotScenarioErrorResponse("PROJECT_NOT_FOUND", "Projet introuvable"));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<RobotScenarioErrorResponse> invalidRequest() {
        return ResponseEntity.badRequest().body(new RobotScenarioErrorResponse("INVALID_DRAFT_METADATA",
                "Les métadonnées du DRAFT sont invalides"));
    }
}
