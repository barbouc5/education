package com.scholarmba.ai.robot.dto;

import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotScenarioGenerationResult;

public record GenerateRobotScenarioResponse(
        String schemaVersion,
        RobotPlan plan,
        String fileName,
        String robotSource
) {

    public static GenerateRobotScenarioResponse from(RobotScenarioGenerationResult result) {
        return new GenerateRobotScenarioResponse(
                result.plan().schemaVersion(),
                result.plan(),
                result.fileName(),
                result.robotSource()
        );
    }
}
