package com.scholarmba.ai.robot.dto;

import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotScenarioGenerationResult;
import java.util.UUID;

public record GenerateRobotScenarioResponse(
        String schemaVersion,
        RobotPlan plan,
        String fileName,
        String robotSource,
        boolean published,
        UUID projectId,
        UUID environmentId,
        long configurationVersion
) {

    public static GenerateRobotScenarioResponse from(RobotScenarioGenerationResult result, UUID projectId,
                                                       UUID environmentId, long configurationVersion) {
        return new GenerateRobotScenarioResponse(
                result.plan().schemaVersion(),
                result.plan(),
                result.fileName(),
                result.robotSource(),
                result.published(), projectId, environmentId, configurationVersion
        );
    }
}
