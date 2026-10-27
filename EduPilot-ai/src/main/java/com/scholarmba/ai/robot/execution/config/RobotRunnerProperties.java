package com.scholarmba.ai.robot.execution.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.Duration;

@Component
@ConfigurationProperties(prefix = "edupilot.robot")
public class RobotRunnerProperties {

    private String runnerUrl = "http://127.0.0.1:8090";
    private String runnerToken = "";
    private Duration connectTimeout = Duration.ofSeconds(3);
    private Duration readTimeout = Duration.ofSeconds(10);
    private Path testsDirectory = Path.of("../EduPilot-web/e2e/tests");
    private Duration verifiedAuthorizationTtl = Duration.ofSeconds(30);

    public String getRunnerUrl() {
        return runnerUrl;
    }

    public void setRunnerUrl(String runnerUrl) {
        this.runnerUrl = runnerUrl;
    }

    public String getRunnerToken() {
        return runnerToken;
    }

    public void setRunnerToken(String runnerToken) {
        this.runnerToken = runnerToken;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getReadTimeout() {
        return readTimeout;
    }

    public void setReadTimeout(Duration readTimeout) {
        this.readTimeout = readTimeout;
    }

    public Path getTestsDirectory() {
        return testsDirectory;
    }

    public void setTestsDirectory(Path testsDirectory) {
        this.testsDirectory = testsDirectory;
    }

    public Duration getVerifiedAuthorizationTtl() { return verifiedAuthorizationTtl; }
    public void setVerifiedAuthorizationTtl(Duration value) { verifiedAuthorizationTtl = value; }
}
