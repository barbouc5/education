package com.scholarmba.robotrunner.docker;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.model.ResourceVerificationRequest;
import com.scholarmba.robotrunner.service.ResourceVerificationUnavailableException;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DockerResourceVerifierTest {
    private static final String DIGEST = "sha256:1e8bd923f73c202495f7710c1af52c90f8cb4b127189c817d01b9d6b3db7c83f";

    @Test void defaultRunnerImageReferenceAndCertifiedDigestAreAligned() {
        RobotRunnerProperties properties = new RobotRunnerProperties();
        assertThat(properties.getImage()).isEqualTo("edupilot-robot-framework@" + DIGEST);
        assertThat(properties.getImageDigest()).isEqualTo(DIGEST);
    }

    @Test void runsPhysicalVerifierUsingTheConfiguredImmutableDigestAndReadOnlyResources() {
        RobotRunnerProperties properties = properties();
        AtomicReference<List<String>> runCommand = new AtomicReference<>();
        AtomicReference<Boolean> removed = new AtomicReference<>(false);
        DockerCommandExecutor executor = (command, input, timeout) -> {
            if (command.size() > 1 && command.get(1).equals("run")) {
                runCommand.set(command);
                assertThat(input).isNotEmpty();
                assertThat(timeout).isEqualTo(60);
                return new DockerCommandResult(0,
                        "{\"valid\":true,\"resources\":[],\"keywords\":[],\"errors\":[]}", false);
            }
            if (command.size() > 1 && command.get(1).equals("rm")) removed.set(true);
            return new DockerCommandResult(0, "", false);
        };

        var report = new DockerResourceVerifier(properties, new ObjectMapper(), executor).verify(request());

        assertThat(report.valid()).isTrue();
        assertThat(runCommand.get()).contains("edupilot-robot-framework@" + DIGEST,
                "type=volume,source=edupilot-robot-resources,target=/catalog/resources,readonly",
                "--network", "none", "--read-only", "--cap-drop", "ALL", "--user", "1000:1000",
                "--memory", "256m", "--tmpfs", "/tmp:rw,noexec,nosuid,size=32m")
                .doesNotContain("--privileged", "/var/run/docker.sock");
        assertThat(removed).hasValue(true);
    }

    @Test void reportsDockerExitCodeAndClassifiedStorageFailureWithoutLoggingRawOutput() {
        DockerCommandExecutor executor = (command, input, timeout) -> command.contains("run")
                ? new DockerCommandResult(125, "docker daemon: no space left on device", false)
                : new DockerCommandResult(0, "", false);

        assertThatThrownBy(() -> new DockerResourceVerifier(properties(), new ObjectMapper(), executor).verify(request()))
                .isInstanceOfSatisfying(ResourceVerificationUnavailableException.class, exception -> {
                    assertThat(exception.stage()).isEqualTo("docker_container");
                    assertThat(exception.reason()).isEqualTo("docker_storage_exhausted");
                    assertThat(exception.dockerExitCode()).isEqualTo(125);
                    assertThat(exception.getMessage()).doesNotContain("no space left on device");
                });
    }

    @Test void classifiesDockerDaemonPermissionImageMountAndResourceFailures() {
        assertThat(DockerResourceVerifier.classifyDockerFailure("permission denied while connecting")).isEqualTo("docker_permission_denied");
        assertThat(DockerResourceVerifier.classifyDockerFailure("Cannot connect to the Docker daemon")).isEqualTo("docker_daemon_unavailable");
        assertThat(DockerResourceVerifier.classifyDockerFailure("manifest unknown")).isEqualTo("docker_image_unavailable");
        assertThat(DockerResourceVerifier.classifyDockerFailure("invalid mount config")).isEqualTo("docker_mount_invalid");
        assertThat(DockerResourceVerifier.classifyDockerFailure("container out of memory")).isEqualTo("docker_resource_limit");
        assertThat(DockerResourceVerifier.classifyDockerFailure("unrecognized daemon failure")).isEqualTo("docker_container_nonzero_exit");
    }

    @Test void refusesToCertifyWhenImageReferenceAndAttestedDigestDiffer() {
        RobotRunnerProperties properties = properties();
        properties.setImage("edupilot-robot-framework:18.9.1");
        AtomicReference<Boolean> commandExecutorInvoked = new AtomicReference<>(false);
        DockerCommandExecutor executor = (command, input, timeout) -> {
            commandExecutorInvoked.set(true);
            return new DockerCommandResult(0, "{}", false);
        };

        assertThatThrownBy(() -> new DockerResourceVerifier(properties, new ObjectMapper(), executor).verify(request()))
                .isInstanceOfSatisfying(ResourceVerificationUnavailableException.class, exception -> {
                    assertThat(exception.stage()).isEqualTo("image_resolution");
                    assertThat(exception.reason()).isEqualTo("image_reference_digest_mismatch");
                });
        assertThat(commandExecutorInvoked).hasValue(false);
    }

    @Test void reportsDockerCliAndProcessIoFailuresWithExceptionTypeAvailableToHandler() {
        DockerCommandExecutor executor = (command, input, timeout) -> {
            if (command.contains("run")) throw new java.io.IOException("docker command unavailable");
            return new DockerCommandResult(0, "", false);
        };

        assertThatThrownBy(() -> new DockerResourceVerifier(properties(), new ObjectMapper(), executor).verify(request()))
                .isInstanceOfSatisfying(ResourceVerificationUnavailableException.class, exception -> {
                    assertThat(exception.stage()).isEqualTo("docker_process");
                    assertThat(exception.reason()).isEqualTo("docker_cli_or_io_failure");
                    assertThat(exception.getCause()).isInstanceOf(java.io.IOException.class);
                });
    }

    private RobotRunnerProperties properties() {
        RobotRunnerProperties properties = new RobotRunnerProperties();
        properties.setImage("edupilot-robot-framework@" + DIGEST);
        properties.setImageDigest(DIGEST);
        properties.setE2eDirectory(Path.of("/robot/e2e"));
        properties.setResourcesVolume("edupilot-robot-resources");
        return properties;
    }

    private ResourceVerificationRequest request() {
        return new ResourceVerificationRequest(List.of(new ResourceVerificationRequest.ResourceExpectation("common.robot")),
                List.of(new ResourceVerificationRequest.KeywordExpectation("Example", List.of())));
    }
}
