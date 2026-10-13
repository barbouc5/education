package com.scholarmba.ai.robot;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.catalog.RobotKeywordCatalogService;
import com.scholarmba.ai.robot.service.RobotPlanValidator;

public final class RobotTestFixtures {

    private RobotTestFixtures() {
    }

    public static RobotKeywordCatalogService catalogService() {
        RobotKeywordCatalogService service = new RobotKeywordCatalogService(new ObjectMapper());
        service.initialize();
        return service;
    }

    public static RobotPlanValidator validator() {
        return new RobotPlanValidator(catalogService());
    }
}
