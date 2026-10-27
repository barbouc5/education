package com.scholarmba.ai.robot.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

public record RobotScenarioErrorResponse(String code, String message,
                                         @JsonInclude(JsonInclude.Include.NON_NULL)
                                         String catalogEligibilityStatus) {
    public RobotScenarioErrorResponse(String code, String message) {
        this(code, message, null);
    }
}
