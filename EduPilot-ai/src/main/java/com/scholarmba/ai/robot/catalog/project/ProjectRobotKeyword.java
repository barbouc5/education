package com.scholarmba.ai.robot.catalog.project;

import com.scholarmba.ai.robot.catalog.RobotKeywordDefinition;

import java.util.List;
import java.util.UUID;

public record ProjectRobotKeyword(
        UUID id,
        UUID resourceId,
        String name,
        String normalizedName,
        String businessDescription,
        int displayOrder,
        List<ProjectRobotKeywordArgument> arguments
) {
    public ProjectRobotKeyword {
        arguments = arguments == null ? List.of() : List.copyOf(arguments);
    }

    public RobotKeywordDefinition toLegacyDefinition() {
        return new RobotKeywordDefinition(name, arguments.stream()
                .map(ProjectRobotKeywordArgument::toLegacyDefinition)
                .toList());
    }
}
