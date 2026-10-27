package com.scholarmba.ai.robot.catalog.admin.controller;

import com.scholarmba.ai.project.security.CurrentActorProvider;
import com.scholarmba.ai.project.security.ProjectAuthorizationService;
import com.scholarmba.ai.robot.catalog.admin.dto.CatalogEligibilityResponse;
import com.scholarmba.ai.robot.catalog.project.DesignCatalogService;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/test-projects/{projectId}/robot-catalog/design-eligibility")
public class DesignCatalogEligibilityController {
    private final DesignCatalogService catalogs;
    private final CurrentActorProvider actors;
    private final ProjectAuthorizationService permissions;
    public DesignCatalogEligibilityController(DesignCatalogService catalogs, CurrentActorProvider actors, ProjectAuthorizationService permissions) {
        this.catalogs = catalogs; this.actors = actors; this.permissions = permissions;
    }
    @GetMapping
    public ResponseEntity<CatalogEligibilityResponse> eligibility(@PathVariable UUID projectId) {
        permissions.require(actors.currentActor(), projectId, ProjectAuthorizationService.Permission.PROJECT_ACCESS);
        try {
            var catalog = catalogs.loadRequiredForDesign(projectId);
            return ResponseEntity.ok(new CatalogEligibilityResponse(projectId, catalog.configurationVersion(), true,
                    "DESIGN_READY", "Conception disponible"));
        } catch (ProjectRobotCatalogUnavailableException e) {
            return ResponseEntity.status(409).body(new CatalogEligibilityResponse(projectId, e.configurationVersion(), false,
                    e.catalogEligibilityStatus(), e.getMessage()));
        }
    }
}
