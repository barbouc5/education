package com.scholarmba.ai.robot.catalog;

import java.util.List;

public record RobotKeywordDefinition(String name, List<RobotArgumentDefinition> arguments) {

    public RobotKeywordDefinition {
        arguments = arguments == null ? List.of() : List.copyOf(arguments);
    }
}
