package com.scholarmba.ai.robot.execution.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public class RobotExecutionRequest {

    @NotBlank
    @Size(max = 128)
    @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9._-]{0,121}\\.robot")
    private String suite;
    private UUID projectId;
    private UUID environmentId;

    public String getSuite() {
        return suite;
    }

    public void setSuite(String suite) {
        this.suite = suite;
    }

    public UUID getProjectId() { return projectId; }
    public void setProjectId(UUID projectId) { this.projectId = projectId; }
    public UUID getEnvironmentId() { return environmentId; }
    public void setEnvironmentId(UUID environmentId) { this.environmentId = environmentId; }

    @JsonAnySetter
    void rejectUnknownProperty(String property, Object value) {
        throw new IllegalArgumentException("Propriete JSON inconnue");
    }
}
