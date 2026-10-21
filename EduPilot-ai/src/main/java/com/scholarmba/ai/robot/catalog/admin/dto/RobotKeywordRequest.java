package com.scholarmba.ai.robot.catalog.admin.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record RobotKeywordRequest(
        @NotNull UUID resourceId,
        @NotBlank @Size(max = 120) String name,
        @Size(max = 1000) String businessDescription,
        @PositiveOrZero int displayOrder,
        boolean active,
        @NotNull @Size(max = 10) List<@Valid RobotKeywordArgumentRequest> arguments,
        @NotNull @Positive Long expectedConfigurationVersion
) { }
