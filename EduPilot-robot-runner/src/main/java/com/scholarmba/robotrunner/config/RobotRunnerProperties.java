package com.scholarmba.robotrunner.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.nio.file.Path;
import java.time.Duration;

@Validated
@ConfigurationProperties(prefix = "robot-runner")
public class RobotRunnerProperties {

    @NotBlank
    private String image = "edupilot-robot-runner:18.9.1";
    @NotNull
    private Path e2eDirectory;
    @NotNull
    private Path resultsDirectory;
    private String suitesVolume;
    private String resourcesVolume;
    private String resultsVolume;
    @NotBlank
    private String dockerNetwork = "bridge";
    @NotBlank
    private String baseUrl = "http://host.docker.internal:4200";
    @NotBlank
    @Pattern(regexp = "chromium|firefox|webkit")
    private String browser = "chromium";
    private boolean headless = true;
    @NotNull
    private Duration timeout = Duration.ofMinutes(5);
    @Min(1)
    @Max(16)
    private int maxConcurrentExecutions = 2;
    @Min(1024)
    @Max(10_000_000)
    private int maxLogBytes = 262_144;
    @NotBlank
    private String authToken;
    @NotBlank private String runnerId = "edupilot-runner-local";
    @NotBlank private String verifierVersion = "1";
    @NotBlank private String imageDigest = "unconfigured";
    @NotBlank private String signingKeyId = "default";
    private String signingPrivateKey;
    private Path signingPrivateKeyFile;
    @NotNull private Duration certificationTtl = Duration.ofMinutes(15);

    public String getImage() { return image; }
    public void setImage(String image) { this.image = image; }
    public Path getE2eDirectory() { return e2eDirectory; }
    public void setE2eDirectory(Path e2eDirectory) { this.e2eDirectory = e2eDirectory; }
    public Path getResultsDirectory() { return resultsDirectory; }
    public void setResultsDirectory(Path resultsDirectory) { this.resultsDirectory = resultsDirectory; }
    public String getSuitesVolume() { return suitesVolume; }
    public void setSuitesVolume(String suitesVolume) { this.suitesVolume = suitesVolume; }
    public String getResourcesVolume() { return resourcesVolume; }
    public void setResourcesVolume(String resourcesVolume) { this.resourcesVolume = resourcesVolume; }
    public String getResultsVolume() { return resultsVolume; }
    public void setResultsVolume(String resultsVolume) { this.resultsVolume = resultsVolume; }
    public String getDockerNetwork() { return dockerNetwork; }
    public void setDockerNetwork(String dockerNetwork) { this.dockerNetwork = dockerNetwork; }
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public String getBrowser() { return browser; }
    public void setBrowser(String browser) { this.browser = browser; }
    public boolean isHeadless() { return headless; }
    public void setHeadless(boolean headless) { this.headless = headless; }
    public Duration getTimeout() { return timeout; }
    public void setTimeout(Duration timeout) { this.timeout = timeout; }
    public int getMaxConcurrentExecutions() { return maxConcurrentExecutions; }
    public void setMaxConcurrentExecutions(int value) { this.maxConcurrentExecutions = value; }
    public int getMaxLogBytes() { return maxLogBytes; }
    public void setMaxLogBytes(int maxLogBytes) { this.maxLogBytes = maxLogBytes; }
    public String getAuthToken() { return authToken; }
    public void setAuthToken(String authToken) { this.authToken = authToken; }
    public String getRunnerId() { return runnerId; } public void setRunnerId(String value) { runnerId = value; }
    public String getVerifierVersion() { return verifierVersion; } public void setVerifierVersion(String value) { verifierVersion = value; }
    public String getImageDigest() { return imageDigest; } public void setImageDigest(String value) { imageDigest = value; }
    public String getSigningKeyId() { return signingKeyId; } public void setSigningKeyId(String value) { signingKeyId = value; }
    public String getSigningPrivateKey() { return signingPrivateKey; } public void setSigningPrivateKey(String value) { signingPrivateKey = value; }
    public Path getSigningPrivateKeyFile() { return signingPrivateKeyFile; } public void setSigningPrivateKeyFile(Path value) { signingPrivateKeyFile = value; }
    public Duration getCertificationTtl() { return certificationTtl; } public void setCertificationTtl(Duration value) { certificationTtl = value; }
}
