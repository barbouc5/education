package com.scholarmba.ai.robot;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.catalog.RobotKeywordCatalogService;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeyword;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeywordArgument;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotProfile;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotResource;
import com.scholarmba.ai.robot.service.RobotPlanValidator;

import java.util.List;
import java.util.UUID;

public final class RobotTestFixtures {

    private RobotTestFixtures() {
    }

    public static RobotKeywordCatalogService catalogService() {
        RobotKeywordCatalogService service = new RobotKeywordCatalogService(new ObjectMapper());
        service.initialize();
        return service;
    }

    public static RobotPlanValidator validator() {
        return new RobotPlanValidator();
    }

    public static ProjectRobotCatalogSnapshot catalogSnapshot() {
        UUID projectId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID resourceId = UUID.fromString("00000000-0000-0000-0000-000000002001");
        return new ProjectRobotCatalogSnapshot(
                projectId,
                1,
                new ProjectRobotProfile(projectId, "1.0", "Ouvrir le navigateur",
                        "Fermer le navigateur avec diagnostic", true, true),
                List.of(new ProjectRobotResource(resourceId, "common", "Common",
                        "common.robot", null, 0)),
                List.of(
                        new ProjectRobotKeyword(UUID.randomUUID(), resourceId, "Aller a la page EduPilot",
                                "alleralapageedupilot", null, 0, List.of(
                                new ProjectRobotKeywordArgument(UUID.randomUUID(), 0, "path", "ROUTE", 32,
                                        true, List.of("/dashboard", "/eleves", "/classes", "/enseignants",
                                        "/cours", "/notes", "/absences", "/bulletins", "/ia",
                                        "/administration")))),
                        new ProjectRobotKeyword(UUID.randomUUID(), resourceId, "Verifier le shell EduPilot",
                                "verifierleshelledupilot", null, 1, List.of()),
                        new ProjectRobotKeyword(UUID.randomUUID(), resourceId, "Verifier le titre de page",
                                "verifierletitredepage", null, 2, List.of(
                                new ProjectRobotKeywordArgument(UUID.randomUUID(), 0, "title", "TEXT", 120,
                                        true, List.of())))
                )
        );
    }
}
