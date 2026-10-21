package com.scholarmba.ai.robot.execution.controller;

import com.scholarmba.ai.robot.execution.dto.RobotExecutionErrorResponse;
import com.scholarmba.ai.robot.execution.model.InvalidRobotExecutionException;
import com.scholarmba.ai.robot.execution.model.RobotExecutionNotFoundException;
import com.scholarmba.ai.robot.execution.model.RobotRunnerTimeoutException;
import com.scholarmba.ai.robot.execution.model.RobotRunnerUnavailableException;
import com.scholarmba.ai.project.model.ProjectConfigurationException;
import com.scholarmba.ai.project.model.ProjectNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = RobotExecutionController.class)
public class RobotExecutionExceptionHandler {

    @ExceptionHandler({
            InvalidRobotExecutionException.class,
            MethodArgumentNotValidException.class,
            HttpMessageNotReadableException.class
    })
    ResponseEntity<RobotExecutionErrorResponse> invalidRequest() {
        return error(HttpStatus.BAD_REQUEST, "INVALID_ROBOT_EXECUTION", "Requete d execution Robot invalide");
    }

    @ExceptionHandler({ProjectConfigurationException.class, ProjectNotFoundException.class})
    ResponseEntity<RobotExecutionErrorResponse> invalidProjectContext() {
        return error(HttpStatus.CONFLICT, "PROJECT_CONTEXT_INVALID",
                "Projet ou environnement indisponible pour Robot Framework");
    }

    @ExceptionHandler(RobotExecutionNotFoundException.class)
    ResponseEntity<RobotExecutionErrorResponse> notFound() {
        return error(HttpStatus.NOT_FOUND, "ROBOT_EXECUTION_NOT_FOUND", "Execution ou rapport Robot introuvable");
    }

    @ExceptionHandler(RobotRunnerTimeoutException.class)
    ResponseEntity<RobotExecutionErrorResponse> timeout() {
        return error(HttpStatus.GATEWAY_TIMEOUT, "ROBOT_RUNNER_TIMEOUT", "Le Robot Runner ne repond pas dans le delai imparti");
    }

    @ExceptionHandler(RobotRunnerUnavailableException.class)
    ResponseEntity<RobotExecutionErrorResponse> unavailable() {
        return error(HttpStatus.BAD_GATEWAY, "ROBOT_RUNNER_UNAVAILABLE", "Le Robot Runner est indisponible");
    }

    private ResponseEntity<RobotExecutionErrorResponse> error(
            HttpStatus status,
            String code,
            String message
    ) {
        return ResponseEntity.status(status).body(new RobotExecutionErrorResponse(code, message));
    }
}
