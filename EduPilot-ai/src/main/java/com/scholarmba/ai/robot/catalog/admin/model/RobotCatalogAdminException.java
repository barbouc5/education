package com.scholarmba.ai.robot.catalog.admin.model;

import java.util.List;

public class RobotCatalogAdminException extends RuntimeException {
    private final String code;
    private final List<String> dependencies;

    public RobotCatalogAdminException(String code, String message) {
        this(code, message, List.of());
    }

    public RobotCatalogAdminException(String code, String message, List<String> dependencies) {
        super(message);
        this.code = code;
        this.dependencies = List.copyOf(dependencies);
    }

    public String code() { return code; }
    public List<String> dependencies() { return dependencies; }
}
