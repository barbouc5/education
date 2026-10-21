package com.scholarmba.ai.robot.catalog.admin.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

public record RobotResourceAssociationRequest(
        @NotNull @PositiveOrZero Integer importOrder,
        @NotNull @Positive Long expectedConfigurationVersion
) { }
