package com.scholarmba.ai.robot.catalog.admin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record RobotProfileRequest(
        @NotBlank @Size(max = 20) String catalogVersion,
        @NotBlank @Size(max = 120) String testSetupKeyword,
        @NotBlank @Size(max = 120) String testTeardownKeyword,
        @NotNull @Positive Long expectedConfigurationVersion
) { }
