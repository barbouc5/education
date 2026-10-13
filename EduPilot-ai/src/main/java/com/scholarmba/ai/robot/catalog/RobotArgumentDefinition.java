package com.scholarmba.ai.robot.catalog;

import java.util.List;

public record RobotArgumentDefinition(
        String name,
        String type,
        int maxLength,
        List<String> allowedValues
) {

    public RobotArgumentDefinition {
        allowedValues = allowedValues == null ? List.of() : List.copyOf(allowedValues);
    }
}
