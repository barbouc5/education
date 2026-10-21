package com.scholarmba.ai.robot.catalog.project;

import com.scholarmba.ai.robot.catalog.RobotArgumentDefinition;

import java.util.List;
import java.util.UUID;

public record ProjectRobotKeywordArgument(
        UUID id,
        int position,
        String name,
        String type,
        int maxLength,
        boolean required,
        List<String> allowedValues
) {
    public ProjectRobotKeywordArgument {
        allowedValues = allowedValues == null ? List.of() : List.copyOf(allowedValues);
    }

    public RobotArgumentDefinition toLegacyDefinition() {
        return new RobotArgumentDefinition(name, type, maxLength, allowedValues);
    }
}
