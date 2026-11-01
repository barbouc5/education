package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.robot.dto.RobotScenarioErrorResponse;
import com.scholarmba.ai.robot.exception.InvalidRobotPlanException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Keep catalog, mapping and malformed-input diagnostics consistent with the preview API. */
@RestControllerAdvice(assignableTypes = {StructuredScenarioVersionController.class, ScenarioFinalizationController.class})
public class StructuredScenarioVersionExceptionHandler extends DeterministicPreviewExceptionHandler {
    @Override
    ResponseEntity<RobotScenarioErrorResponse> preview(PreviewException error) {
        return ResponseEntity.status(error.status()).body(new RobotScenarioErrorResponse(error.code(),
                "Opération sur la version structurée refusée"));
    }
    @ExceptionHandler(com.scholarmba.ai.robot.exception.OllamaUnavailableException.class)
    ResponseEntity<RobotScenarioErrorResponse> unavailable() {
        return ResponseEntity.status(502).body(new RobotScenarioErrorResponse("AI_SERVICE_UNAVAILABLE", "IA indisponible. Le DRAFT sauvegardé est conservé."));
    }
    @ExceptionHandler(com.scholarmba.ai.robot.exception.MalformedOllamaResponseException.class)
    ResponseEntity<RobotScenarioErrorResponse> malformed() {
        return ResponseEntity.status(502).body(new RobotScenarioErrorResponse("AI_RESPONSE_INVALID", "Proposition IA invalide. Le DRAFT sauvegardé est conservé."));
    }
    @ExceptionHandler(InvalidRobotPlanException.class)
    ResponseEntity<RobotScenarioErrorResponse> plan(InvalidRobotPlanException error) {
        return ResponseEntity.unprocessableEntity().body(new RobotScenarioErrorResponse("PLAN_INVALID", error.getMessage()));
    }
}
