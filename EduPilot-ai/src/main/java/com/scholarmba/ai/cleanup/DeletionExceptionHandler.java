package com.scholarmba.ai.cleanup;

import com.scholarmba.ai.robot.preview.PreviewException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestControllerAdvice(assignableTypes = DeletionController.class)
public class DeletionExceptionHandler {
    @ExceptionHandler(PreviewException.class)
    public ResponseEntity<?> domain(PreviewException e) {
        String message = switch (e.code()) {
            case "PROJECT_PERMISSION_DENIED" -> "Suppression impossible : vous ne disposez pas des autorisations nécessaires pour ce projet.";
            case "DELETION_NAME_MISMATCH" -> "Saisissez le nom exact de l’élément.";
            case "DELETION_CONFIRMATION_REQUIRED" -> "La confirmation est obligatoire.";
            case "DELETION_CONFLICT" -> "Les données ont changé. Rechargez les dépendances avant de confirmer.";
            case "DELETION_TARGET_NOT_FOUND" -> "Élément introuvable dans ce projet.";
            default -> "Accès ou opération refusée par le serveur.";
        };
        return ResponseEntity.status(e.status()).body(Map.of("code", e.code(), "message", message));
    }
    @ExceptionHandler(DeletionBlockedException.class)
    public ResponseEntity<?> blocked(DeletionBlockedException e) {
        return ResponseEntity.status(409).body(Map.of("code", "DELETION_BLOCKED", "message", e.getMessage(), "dependencies", e.blockers()));
    }
    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<?> conflict(DataAccessException e) {
        // FK failures, deadlocks and concurrent writers all roll back the transaction; never leak SQL.
        return ResponseEntity.status(409).body(Map.of("code", "DELETION_CONFLICT", "message", "Suppression annulée : une dépendance ou une modification concurrente empêche cette opération."));
    }
}
