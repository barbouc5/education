package com.scholarmba.ai.robot.catalog.admin.dto;

import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeywordArgument;

import java.util.List;
import java.util.UUID;

public record RobotKeywordArgumentAdminResponse(
        UUID id, int position, String name, String type, int maxLength, boolean required,
        List<String> allowedValues
) {
    public static RobotKeywordArgumentAdminResponse from(AdminRobotKeywordArgument argument) {
        return new RobotKeywordArgumentAdminResponse(argument.id(), argument.position(), argument.name(),
                argument.type(), argument.maxLength(), argument.required(), argument.allowedValues());
    }
}
