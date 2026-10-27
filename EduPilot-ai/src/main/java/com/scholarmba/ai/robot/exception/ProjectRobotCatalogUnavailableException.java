package com.scholarmba.ai.robot.exception;

public class ProjectRobotCatalogUnavailableException extends RuntimeException {
    private final String catalogEligibilityStatus;
    private final Long configurationVersion;

    public ProjectRobotCatalogUnavailableException(String message) {
        this(message, null, null);
    }

    public ProjectRobotCatalogUnavailableException(String message, String catalogEligibilityStatus) {
        this(message, catalogEligibilityStatus, null);
    }

    public ProjectRobotCatalogUnavailableException(String message, String catalogEligibilityStatus,
                                                    Long configurationVersion) {
        super(message);
        this.catalogEligibilityStatus = catalogEligibilityStatus;
        this.configurationVersion = configurationVersion;
    }

    public String catalogEligibilityStatus() { return catalogEligibilityStatus; }
    public Long configurationVersion() { return configurationVersion; }
}
