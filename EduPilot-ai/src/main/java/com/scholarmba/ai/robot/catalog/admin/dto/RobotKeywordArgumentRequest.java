package com.scholarmba.ai.robot.catalog.admin.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

public record RobotKeywordArgumentRequest(
        @Min(0) @Max(9) int position,
        @NotBlank @Size(max = 80) String name,
        @NotBlank String type,
        @Min(1) @Max(200) int maxLength,
        boolean required,
        @NotNull @Size(max = 100) List<@NotBlank @Size(max = 200) String> allowedValues
) { }
