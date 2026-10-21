package com.scholarmba.ai.robot.catalog.project;

import java.util.UUID;

public record ProjectRobotProfile(
        UUID projectId,
        String catalogVersion,
        String testSetupKeyword,
        String testTeardownKeyword,
        boolean catalogConfigured,
        boolean resourcesConfigured
) {
}
