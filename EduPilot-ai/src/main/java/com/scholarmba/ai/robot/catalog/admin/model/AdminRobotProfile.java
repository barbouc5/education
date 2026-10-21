package com.scholarmba.ai.robot.catalog.admin.model;

import java.time.Instant;
import java.util.UUID;

public record AdminRobotProfile(
        UUID projectId, String catalogVersion, String testSetupKeyword, String testTeardownKeyword,
        boolean catalogConfigured, boolean resourcesConfigured,
        Long validatedConfigurationVersion, Instant validatedAt, Instant activatedAt
) { }
