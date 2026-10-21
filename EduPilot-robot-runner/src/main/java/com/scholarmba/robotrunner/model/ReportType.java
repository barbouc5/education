package com.scholarmba.robotrunner.model;

import java.util.Arrays;

public enum ReportType {
    REPORT("report.html", "text/html"),
    LOG("log.html", "text/html"),
    OUTPUT("output.xml", "application/xml");

    private final String fileName;
    private final String mediaType;

    ReportType(String fileName, String mediaType) {
        this.fileName = fileName;
        this.mediaType = mediaType;
    }

    public String fileName() { return fileName; }
    public String mediaType() { return mediaType; }

    public static ReportType fromPath(String value) {
        return Arrays.stream(values())
                .filter(type -> type.fileName.equals(value))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Type de rapport non autorise"));
    }
}
