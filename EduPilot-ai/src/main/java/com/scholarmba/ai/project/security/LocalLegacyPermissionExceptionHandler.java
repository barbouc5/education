package com.scholarmba.ai.project.security;

import com.scholarmba.ai.robot.preview.PreviewException;
import com.scholarmba.ai.robot.controller.RobotScenarioController;
import com.scholarmba.ai.robot.execution.controller.RobotExecutionController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestControllerAdvice(assignableTypes = {RobotScenarioController.class, RobotExecutionController.class})
public class LocalLegacyPermissionExceptionHandler {
    @ExceptionHandler(PreviewException.class)
    public ResponseEntity<?> denied(PreviewException error) {
        return ResponseEntity.status(error.status()).body(Map.of("code", error.code(), "message", error.code()));
    }
}
