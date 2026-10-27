package com.scholarmba.ai.robot.execution.client;

import com.scholarmba.ai.robot.execution.dto.RobotExecutionResponse;
import com.scholarmba.ai.robot.execution.model.RobotReport;
import com.scholarmba.ai.robot.execution.model.RobotReportType;
import com.scholarmba.ai.robot.execution.dto.VerifiedRobotExecutionSpec;

import java.util.UUID;

public interface RobotRunnerClient {
    RobotExecutionResponse start(String suite, String baseUrl);

    RobotExecutionResponse startVerified(VerifiedRobotExecutionSpec specification);

    RobotExecutionResponse get(UUID id);

    RobotReport report(UUID id, RobotReportType type);
}
