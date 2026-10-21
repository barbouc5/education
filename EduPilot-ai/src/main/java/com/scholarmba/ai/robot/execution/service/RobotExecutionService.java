package com.scholarmba.ai.robot.execution.service;

import com.scholarmba.ai.robot.execution.client.RobotRunnerClient;
import com.scholarmba.ai.robot.execution.dto.RobotExecutionResponse;
import com.scholarmba.ai.robot.execution.model.RobotReport;
import com.scholarmba.ai.robot.execution.model.RobotReportType;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class RobotExecutionService {

    private final RobotRunnerClient runnerClient;

    public RobotExecutionService(RobotRunnerClient runnerClient) {
        this.runnerClient = runnerClient;
    }

    public RobotExecutionResponse start(String suite, String baseUrl) {
        return runnerClient.start(suite, baseUrl);
    }

    public RobotExecutionResponse get(UUID id) {
        return runnerClient.get(id);
    }

    public RobotReport report(UUID id, RobotReportType type) {
        return runnerClient.report(id, type);
    }
}
