package com.scholarmba.ai.robot.execution.model;

public record RobotReport(byte[] content, RobotReportType type) {

    public RobotReport {
        content = content.clone();
    }

    @Override
    public byte[] content() {
        return content.clone();
    }
}
