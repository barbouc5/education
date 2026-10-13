package com.scholarmba.ai.robot.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;

public class GenerateRobotScenarioRequest {

    private String scenario;

    public String getScenario() {
        return scenario;
    }

    public void setScenario(String scenario) {
        this.scenario = scenario;
    }

    @JsonAnySetter
    void rejectUnknownProperty(String property, Object value) {
        throw new IllegalArgumentException("Propriete JSON inconnue : " + property);
    }
}
