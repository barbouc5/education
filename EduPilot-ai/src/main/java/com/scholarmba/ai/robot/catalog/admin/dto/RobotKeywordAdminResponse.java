package com.scholarmba.ai.robot.catalog.admin.dto;

import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeyword;

import java.util.List;
import java.util.UUID;

public record RobotKeywordAdminResponse(
        UUID id, UUID resourceId, String name, String normalizedName, String businessDescription,
        boolean active, int displayOrder, List<RobotKeywordArgumentAdminResponse> arguments
) {
    public static RobotKeywordAdminResponse from(AdminRobotKeyword keyword) {
        return new RobotKeywordAdminResponse(keyword.id(), keyword.resourceId(), keyword.name(),
                keyword.normalizedName(), keyword.businessDescription(), keyword.active(), keyword.displayOrder(),
                keyword.arguments().stream().map(RobotKeywordArgumentAdminResponse::from).toList());
    }
}
