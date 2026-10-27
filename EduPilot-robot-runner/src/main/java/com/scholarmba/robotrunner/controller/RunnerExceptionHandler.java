package com.scholarmba.robotrunner.controller;

import com.scholarmba.robotrunner.service.ExecutionCapacityException;
import com.scholarmba.robotrunner.service.ExecutionNotFoundException;
import com.scholarmba.robotrunner.service.InvalidSuiteException;
import com.scholarmba.robotrunner.service.ResourceVerificationUnavailableException;
import com.scholarmba.robotrunner.service.VerifiedAuthorizationException;
import com.scholarmba.robotrunner.service.VerifiedBundleException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

@RestControllerAdvice
public class RunnerExceptionHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(RunnerExceptionHandler.class);

    @ExceptionHandler({InvalidSuiteException.class, MethodArgumentNotValidException.class, IllegalArgumentException.class})
    ResponseEntity<Map<String, String>> invalidRequest() {
        return response(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Requete d execution invalide");
    }

    @ExceptionHandler(ExecutionNotFoundException.class)
    ResponseEntity<Map<String, String>> notFound() {
        return response(HttpStatus.NOT_FOUND, "NOT_FOUND", "Execution ou rapport introuvable");
    }

    @ExceptionHandler(ExecutionCapacityException.class)
    ResponseEntity<Map<String, String>> capacityReached() {
        return response(HttpStatus.TOO_MANY_REQUESTS, "CAPACITY_REACHED", "Capacite du runner atteinte");
    }

    @ExceptionHandler(ResourceVerificationUnavailableException.class)
    ResponseEntity<Map<String, String>> verificationUnavailable(ResourceVerificationUnavailableException exception) {
        LOGGER.warn("runner_physical_certification_unavailable stage={} reason={} exceptionType={} dockerExitCode={}",
                exception.stage(), exception.reason(),
                exception.getCause() == null ? exception.getClass().getSimpleName() : exception.getCause().getClass().getSimpleName(),
                exception.dockerExitCode());
        return response(HttpStatus.SERVICE_UNAVAILABLE, "VERIFICATION_UNAVAILABLE", "Verification physique Robot indisponible");
    }

    @ExceptionHandler(VerifiedBundleException.class)
    ResponseEntity<Map<String, String>> invalidBundle() {
        return response(HttpStatus.BAD_REQUEST, "VERIFIED_BUNDLE_REJECTED", "Bundle d execution verifie invalide");
    }

    @ExceptionHandler(VerifiedAuthorizationException.class)
    ResponseEntity<Map<String, String>> invalidAuthorization(VerifiedAuthorizationException exception) {
        return response(exception.replay() ? HttpStatus.CONFLICT : HttpStatus.UNAUTHORIZED,
                exception.replay() ? "VERIFIED_AUTHORIZATION_REPLAYED" : "VERIFIED_AUTHORIZATION_INVALID",
                "Autorisation d execution verifiee invalide");
    }

    private ResponseEntity<Map<String, String>> response(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(Map.of("code", code, "message", message));
    }
}
