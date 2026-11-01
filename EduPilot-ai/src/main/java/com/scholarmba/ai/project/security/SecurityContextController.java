package com.scholarmba.ai.project.security;

import com.scholarmba.ai.robot.preview.PreviewException;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/security")
public class SecurityContextController {
    private final EduPilotSecurityContext context;
    public SecurityContextController(EduPilotSecurityContext context) { this.context = context; }
    @GetMapping("/me")
    public ResponseEntity<EduPilotSecurityContext.View> me(@RequestParam(required = false) UUID projectId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(context.view(projectId));
    }
    @ExceptionHandler(PreviewException.class)
    public ResponseEntity<?> denied(PreviewException error) {
        return ResponseEntity.status(error.status()).cacheControl(CacheControl.noStore())
                .body(Map.of("code", error.code(), "message", error.code()));
    }
}
