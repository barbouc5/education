package com.scholarmba.ai.robot.model;

import java.util.List;

public record RobotPlan(String schemaVersion, String name, List<RobotStep> steps) {

    public RobotPlan {
        steps = steps == null ? null : List.copyOf(steps);
    }
}
