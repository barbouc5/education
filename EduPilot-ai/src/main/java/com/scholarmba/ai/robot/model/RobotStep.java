package com.scholarmba.ai.robot.model;

import java.util.List;

public record RobotStep(String keyword, List<String> arguments) {

    public RobotStep {
        arguments = arguments == null ? null : List.copyOf(arguments);
    }
}
