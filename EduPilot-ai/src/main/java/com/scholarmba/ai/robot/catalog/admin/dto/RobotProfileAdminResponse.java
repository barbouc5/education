package com.scholarmba.ai.robot.catalog.admin.dto;

import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotProfile;

import java.time.Instant;

public record RobotProfileAdminResponse(
        String catalogVersion, String testSetupKeyword, String testTeardownKeyword,
        boolean catalogConfigured, boolean resourcesConfigured,
        Long validatedConfigurationVersion, Instant validatedAt, Instant activatedAt
) {
    public RobotProfileAdminResponse(String catalogVersion, String testSetupKeyword, String testTeardownKeyword,
                                     boolean catalogConfigured, boolean resourcesConfigured) {
        this(catalogVersion, testSetupKeyword, testTeardownKeyword, catalogConfigured, resourcesConfigured,
                null, null, null);
    }

    public static RobotProfileAdminResponse from(AdminRobotProfile profile) {
        return new RobotProfileAdminResponse(profile.catalogVersion(), profile.testSetupKeyword(),
                profile.testTeardownKeyword(), profile.catalogConfigured(), profile.resourcesConfigured(),
                profile.validatedConfigurationVersion(), profile.validatedAt(), profile.activatedAt());
    }
}
