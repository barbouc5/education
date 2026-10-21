package com.scholarmba.ai.robot.catalog.admin.model;

import java.util.List;
import java.util.UUID;

public record AdminRobotKeyword(
        UUID id, UUID projectId, UUID resourceId, String name, String normalizedName,
        String businessDescription, boolean active, int displayOrder,
        List<AdminRobotKeywordArgument> arguments
) {
    public AdminRobotKeyword {
        arguments = arguments == null ? List.of() : List.copyOf(arguments);
    }
}
