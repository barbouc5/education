package com.scholarmba.ai.robot.scenario.audit;

import com.scholarmba.ai.robot.dto.RobotScenarioErrorResponse;
import com.scholarmba.ai.robot.preview.PreviewException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice(assignableTypes = ScenarioPreparationAuditController.class)
public class ScenarioPreparationAuditExceptionHandler {
    @ExceptionHandler(PreviewException.class)
    ResponseEntity<RobotScenarioErrorResponse> domain(PreviewException e) {
        return ResponseEntity.status(e.status()).body(new RobotScenarioErrorResponse(e.code(), "Lecture des audits refusee"));
    }
}
