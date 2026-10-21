package com.scholarmba.ai.robot.catalog.admin.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record VersionedCatalogRequest(@NotNull @Positive Long expectedConfigurationVersion) { }
