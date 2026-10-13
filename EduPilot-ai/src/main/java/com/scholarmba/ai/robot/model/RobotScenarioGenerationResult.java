package com.scholarmba.ai.robot.model;

public record RobotScenarioGenerationResult(
        RobotPlan plan,
        String fileName,
        String robotSource
) {
}
