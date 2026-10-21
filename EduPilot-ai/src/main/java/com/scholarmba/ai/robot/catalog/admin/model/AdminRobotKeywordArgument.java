package com.scholarmba.ai.robot.catalog.admin.model;

import java.util.List;
import java.util.UUID;

public record AdminRobotKeywordArgument(
        UUID id, int position, String name, String type, int maxLength, boolean required,
        List<String> allowedValues
) {
    public AdminRobotKeywordArgument {
        allowedValues = allowedValues == null ? List.of() : List.copyOf(allowedValues);
    }
}
