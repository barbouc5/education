package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.robot.specification.RobotPlanAssemblyResult;

/** Deliberately has neither previewId nor expiresAt. Generic errors keep their existing DTO. */
public record RobotPlanPreviewRefusalResponse(String code, String message,
        RobotPlanPreviewAnalysis analysis, RobotPlanAssemblyResult robotPlanAssembly) { }
