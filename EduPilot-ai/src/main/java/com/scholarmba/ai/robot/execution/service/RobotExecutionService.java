package com.scholarmba.ai.robot.execution.service;

import com.scholarmba.ai.robot.execution.client.RobotRunnerClient;
import com.scholarmba.ai.robot.execution.dto.RobotExecutionResponse;
import com.scholarmba.ai.robot.execution.model.RobotReport;
import com.scholarmba.ai.robot.execution.model.RobotReportType;
import com.scholarmba.ai.robot.execution.model.InvalidRobotExecutionException;
import com.scholarmba.ai.robot.scenario.persistence.RobotScenarioPersistenceRepository;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class RobotExecutionService {

    private final RobotRunnerClient runnerClient;
    private final RobotScenarioPersistenceRepository scenarios;

    public RobotExecutionService(RobotRunnerClient runnerClient, RobotScenarioPersistenceRepository scenarios) {
        this.runnerClient = runnerClient;
        this.scenarios = scenarios;
    }

    public RobotExecutionResponse start(UUID projectId, String suite, String baseUrl) {
        if ((suite != null && suite.matches("scenario-[0-9a-f]{32}\\.robot"))
                || scenarios.isPublishedDeterministicSuiteReference(projectId, suite)) {
            throw new InvalidRobotExecutionException();
        }
        return runnerClient.start(suite, baseUrl);
    }

    public RobotExecutionResponse get(UUID id) {
        return runnerClient.get(id);
    }

    public RobotReport report(UUID id, RobotReportType type) {
        return runnerClient.report(id, type);
    }
}
