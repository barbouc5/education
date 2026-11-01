package com.scholarmba.ai.robot.catalog.admin.controller;

import com.scholarmba.ai.robot.catalog.admin.dto.LocalCatalogPreparationResponse;
import com.scholarmba.ai.robot.catalog.admin.service.LocalDemoCatalogPreparationService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Convenience action enabled only by the local Compose profile and explicit local flag. */
@RestController
@Profile("local")
@ConditionalOnProperty(name = "edupilot.local.catalog-preparation.enabled", havingValue = "true")
@RequestMapping("/api/test-projects/{projectId}/robot-catalog")
public class LocalDemoCatalogPreparationController {
    private final LocalDemoCatalogPreparationService preparation;
    private final com.scholarmba.ai.robot.catalog.admin.service.StandardRobotCatalogProvisioning provisioning;

    public LocalDemoCatalogPreparationController(LocalDemoCatalogPreparationService preparation,
            com.scholarmba.ai.robot.catalog.admin.service.StandardRobotCatalogProvisioning provisioning) {
        this.preparation = preparation;
        this.provisioning = provisioning;
    }

    @PostMapping("/prepare-local")
    public LocalCatalogPreparationResponse prepare(@PathVariable UUID projectId) {
        provisioning.initializeForRepair(projectId); // only entirely absent configuration is seeded
        var result = preparation.prepareConfiguredProject(projectId);
        provisioning.recordResult(result);
        return result;
    }
}
