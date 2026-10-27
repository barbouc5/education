package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.robot.dto.RobotScenarioErrorResponse;
import com.scholarmba.ai.robot.exception.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice(assignableTypes = RobotPlanPreviewController.class)
public class RobotPlanPreviewExceptionHandler {
    @ExceptionHandler(RobotPlanPreviewNotAssembledException.class)
    ResponseEntity<RobotPlanPreviewRefusalResponse> notAssembled(RobotPlanPreviewNotAssembledException e) {
        return ResponseEntity.status(409).body(new RobotPlanPreviewRefusalResponse(e.code(),
                "Operation preview/DRAFT refusee", e.analysis(), e.assembly()));
    }

    @ExceptionHandler(PreviewException.class)
    ResponseEntity<RobotScenarioErrorResponse> preview(PreviewException e) {
        return ResponseEntity.status(e.status()).body(new RobotScenarioErrorResponse(e.code(), "Operation preview/DRAFT refusee"));
    }
    @ExceptionHandler(ProjectRobotCatalogUnavailableException.class)
    ResponseEntity<RobotScenarioErrorResponse> catalog(ProjectRobotCatalogUnavailableException e) {
        return ResponseEntity.status(409).body(new RobotScenarioErrorResponse("PROJECT_ROBOT_CATALOG_UNAVAILABLE",
                "Catalogue certifie indisponible", e.catalogEligibilityStatus()));
    }
    @ExceptionHandler(ProjectNotFoundException.class)
    ResponseEntity<RobotScenarioErrorResponse> project() { return error(404, "PROJECT_NOT_FOUND"); }
    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<RobotScenarioErrorResponse> invalid() { return error(400, "INVALID_BUSINESS_REQUEST"); }
    @ExceptionHandler(MalformedOllamaResponseException.class)
    ResponseEntity<RobotScenarioErrorResponse> malformed() { return error(502, "AI_RESPONSE_INVALID"); }
    @ExceptionHandler(OllamaUnavailableException.class)
    ResponseEntity<RobotScenarioErrorResponse> unavailable() { return error(502, "AI_SERVICE_UNAVAILABLE"); }
    private ResponseEntity<RobotScenarioErrorResponse> error(int status, String code) {
        return ResponseEntity.status(status).body(new RobotScenarioErrorResponse(code, "Operation preview/DRAFT refusee"));
    }
}
