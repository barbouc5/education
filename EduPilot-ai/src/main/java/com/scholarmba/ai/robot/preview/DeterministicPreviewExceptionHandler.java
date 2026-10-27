package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.robot.dto.RobotScenarioErrorResponse;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import com.scholarmba.ai.robot.specification.DeterministicMappingException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = DeterministicPreviewController.class)
public class DeterministicPreviewExceptionHandler {
    @ExceptionHandler(PreviewException.class)
    ResponseEntity<RobotScenarioErrorResponse> preview(PreviewException error) {
        return ResponseEntity.status(error.status()).body(new RobotScenarioErrorResponse(error.code(),
                "Création de la preview déterministe refusée"));
    }

    @ExceptionHandler(DeterministicMappingException.class)
    ResponseEntity<RobotScenarioErrorResponse> mapping(DeterministicMappingException error) {
        String code = error.code() + (error.stepIndex() == null ? "" : "_STEP_" + error.stepIndex());
        return ResponseEntity.unprocessableEntity().body(new RobotScenarioErrorResponse(code,
                error.parameter() == null ? "Étape métier invalide" : "Paramètre invalide : " + error.parameter()));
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

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<RobotScenarioErrorResponse> invalidRequest() {
        return ResponseEntity.badRequest().body(new RobotScenarioErrorResponse("DETERMINISTIC_PREVIEW_REQUEST_INVALID",
                "La demande métier déterministe est invalide"));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<RobotScenarioErrorResponse> unreadable(HttpMessageNotReadableException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof PreviewException preview) return preview(preview);
        }
        return invalidRequest();
    }
}
