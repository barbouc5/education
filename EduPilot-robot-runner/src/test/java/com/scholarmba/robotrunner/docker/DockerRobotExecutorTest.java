package com.scholarmba.robotrunner.docker;

import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DockerRobotExecutorTest {

    @Test
    void buildsAnIsolatedReadOnlyVerificationCommandAgainstTheRealResourceVolume() {
        RobotRunnerProperties properties = new RobotRunnerProperties();
        properties.setImage("edupilot-robot-framework:18.9.1");
        properties.setE2eDirectory(Path.of("/robot/e2e"));
        properties.setResourcesVolume("edupilot-robot-resources");
        DockerResourceVerifier verifier = new DockerResourceVerifier(properties, new com.fasterxml.jackson.databind.ObjectMapper());

        List<String> command = verifier.dockerRunCommand("edupilot-resource-verify-test");

        assertThat(command).startsWith("docker", "run", "--rm", "-i", "--name", "edupilot-resource-verify-test")
                .contains("--network", "none", "--read-only", "--cap-drop", "ALL", "no-new-privileges")
                .contains("--user", "1000:1000", "--pids-limit", "64", "--memory", "256m")
                .contains("type=volume,source=edupilot-robot-resources,target=/catalog/resources,readonly")
                .contains("--entrypoint", "python3", "/opt/edupilot/verify_robot_resources.py")
                .doesNotContain("--privileged", "/var/run/docker.sock", "bash", "sh");
    }

    @Test
    void buildsAFixedHardenedDockerCommand() {
        RobotRunnerProperties properties = new RobotRunnerProperties();
        properties.setImage("edupilot-robot-runner:18.9.1");
        properties.setBaseUrl("http://host.docker.internal:4200");
        properties.setBrowser("firefox");
        properties.setHeadless(false);
        DockerRobotExecutor executor = new DockerRobotExecutor(properties);

        List<String> command = executor.dockerRunCommand(
                java.util.UUID.fromString("00000000-0000-0000-0000-000000000001"),
                "edupilot-robot-id",
                "demo.robot",
                "http://host.docker.internal:4200",
                Path.of("C:/project/e2e/tests"),
                Path.of("C:/project/e2e/resources"),
                Path.of("C:/results/id")
        );

        assertThat(command)
                .startsWith("docker", "run", "--rm", "--name", "edupilot-robot-id")
                .contains("--read-only", "--cap-drop", "ALL", "no-new-privileges")
                .contains("--user", "1000:1000", "--memory", "1g", "--pids-limit", "256")
                .contains("BASE_URL=http://host.docker.internal:4200", "BROWSER=firefox", "HEADLESS=false")
                .contains("edupilot-robot-runner:18.9.1", "/tests/specs/demo.robot");
        assertThat(command.stream().filter(value -> value.startsWith("type=bind")).toList())
                .hasSize(3)
                .anySatisfy(value -> assertThat(value).contains("target=/tests/specs,readonly"))
                .anySatisfy(value -> assertThat(value).contains("target=/tests/resources,readonly"))
                .anySatisfy(value -> assertThat(value).contains("target=/results").doesNotContain("readonly"));
        assertThat(command).doesNotContain("bash", "sh", "powershell", "cmd.exe");
    }

    @Test
    void usesNamedVolumesAndComposeNetworkInsideDockerCompose() {
        RobotRunnerProperties properties = new RobotRunnerProperties();
        properties.setImage("edupilot-robot-framework:18.9.1");
        properties.setBaseUrl("http://web");
        properties.setDockerNetwork("edupilot-network");
        properties.setSuitesVolume("edupilot-robot-suites");
        properties.setResourcesVolume("edupilot-robot-resources");
        properties.setResultsVolume("edupilot-robot-results");
        DockerRobotExecutor executor = new DockerRobotExecutor(properties);
        java.util.UUID id = java.util.UUID.fromString("00000000-0000-0000-0000-000000000001");

        List<String> command = executor.dockerRunCommand(
                id,
                "edupilot-robot-id",
                "demo.robot",
                "http://web",
                Path.of("/robot/e2e/tests"),
                Path.of("/robot/e2e/resources"),
                Path.of("/robot/results").resolve(id.toString())
        );

        assertThat(command)
                .contains("--network", "edupilot-network", "BASE_URL=http://web")
                .contains("type=volume,source=edupilot-robot-suites,target=/tests/specs,readonly")
                .contains("type=volume,source=edupilot-robot-resources,target=/tests/resources,readonly")
                .contains("type=volume,source=edupilot-robot-results,target=/results-root")
                .contains("--outputdir", "/results-root/" + id)
                .doesNotContain("/var/run/docker.sock");
    }

    @Test
    void verifiedCommandUsesOnlyStdinTmpfsAndResultsMount() {
        RobotRunnerProperties properties = new RobotRunnerProperties();
        properties.setImage("edupilot-robot-framework:verified");
        properties.setDockerNetwork("isolated-network");
        DockerRobotExecutor executor = new DockerRobotExecutor(properties);
        var id = java.util.UUID.randomUUID();

        List<String> command = executor.verifiedDockerRunCommand(id, "verified-container", "http://web", Path.of("/results/id"));

        assertThat(command).contains("-i", "--read-only", "--cap-drop", "ALL", "no-new-privileges",
                        "--entrypoint", "python3")
                .anyMatch(value -> value.startsWith("/execution:rw,noexec,nosuid,uid=1000,gid=1000,mode=0700,size="))
                .anyMatch(value -> value.contains("target=/results"));
        assertThat(command).noneMatch(value -> value.contains("target=/tests/specs") || value.contains("target=/tests/resources"));
        assertThat(command).doesNotContain("bash", "sh", "--privileged", "/var/run/docker.sock");
    }

    @Test
    void verifiedVolumeMountExposesOnlyThisExecutionSubdirectory() {
        RobotRunnerProperties properties = new RobotRunnerProperties();
        properties.setResultsVolume("isolated-results");
        var id = java.util.UUID.randomUUID();
        var command = new DockerRobotExecutor(properties).verifiedDockerRunCommand(id, "verified", "http://web", Path.of("/results").resolve(id.toString()));
        assertThat(command).contains("type=volume,source=isolated-results,target=/results,volume-subpath=" + id,
                "OUTPUT_DIR=/results");
        assertThat(command).noneMatch(value -> value.contains("target=/results-root"));
    }
}
