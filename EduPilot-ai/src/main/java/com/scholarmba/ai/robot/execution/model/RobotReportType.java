package com.scholarmba.ai.robot.execution.model;

import org.springframework.http.MediaType;

import java.util.Arrays;

public enum RobotReportType {
    REPORT("report.html", MediaType.TEXT_HTML),
    LOG("log.html", MediaType.TEXT_HTML),
    OUTPUT("output.xml", MediaType.APPLICATION_XML);

    private final String fileName;
    private final MediaType mediaType;

    RobotReportType(String fileName, MediaType mediaType) {
        this.fileName = fileName;
        this.mediaType = mediaType;
    }

    public String fileName() {
        return fileName;
    }

    public MediaType mediaType() {
        return mediaType;
    }

    public static RobotReportType fromPath(String value) {
        return Arrays.stream(values())
                .filter(type -> type.fileName.equals(value))
                .findFirst()
                .orElseThrow(InvalidRobotExecutionException::new);
    }
}
