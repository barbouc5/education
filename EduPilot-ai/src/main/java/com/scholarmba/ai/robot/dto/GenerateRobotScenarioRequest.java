package com.scholarmba.ai.robot.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.util.UUID;

public class GenerateRobotScenarioRequest {

    private String scenario;
    private UUID projectId;
    private UUID environmentId;

    public String getScenario() {
        return scenario;
    }

    public void setScenario(String scenario) {
        this.scenario = scenario;
    }

    public UUID getProjectId() { return projectId; }
    public void setProjectId(UUID projectId) { this.projectId = projectId; }
    public UUID getEnvironmentId() { return environmentId; }
    public void setEnvironmentId(UUID environmentId) { this.environmentId = environmentId; }

    @JsonAnySetter
    void rejectUnknownProperty(String property, Object value) {
        throw new IllegalArgumentException("Propriete JSON inconnue : " + property);
    }
}
