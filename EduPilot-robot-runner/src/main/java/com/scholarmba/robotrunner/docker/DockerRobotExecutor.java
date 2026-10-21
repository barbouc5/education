package com.scholarmba.robotrunner.docker;

import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

@Component
public class DockerRobotExecutor implements RobotExecutor {

    private final RobotRunnerProperties properties;

    public DockerRobotExecutor(RobotRunnerProperties properties) {
        this.properties = properties;
    }

    @Override
    public DockerExecutionResult execute(UUID executionId, String suite, String baseUrl, Path resultDirectory) throws Exception {
        Path e2eRoot = properties.getE2eDirectory().toAbsolutePath().normalize();
        Path tests = e2eRoot.resolve("tests");
        Path resources = e2eRoot.resolve("resources");
        Files.createDirectories(resultDirectory);
        if (hasText(properties.getResultsVolume())) {
            Files.setPosixFilePermissions(
                    resultDirectory,
                    PosixFilePermissions.fromString("rwxrwxrwx")
            );
        }

        String containerName = "edupilot-robot-" + executionId;
        List<String> command = dockerRunCommand(
                executionId,
                containerName,
                suite,
                baseUrl,
                tests,
                resources,
                resultDirectory.toAbsolutePath().normalize()
        );

        Process process = null;
        CompletableFuture<String> logsFuture = null;
        try {
            process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start();
            Process runningProcess = process;
            logsFuture = CompletableFuture.supplyAsync(
                    () -> readBounded(runningProcess.getInputStream(), properties.getMaxLogBytes())
            );

            boolean finished = process.waitFor(properties.getTimeout().toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                stopContainer(containerName);
                process.waitFor(10, TimeUnit.SECONDS);
                if (process.isAlive()) {
                    process.destroyForcibly();
                }
                return new DockerExecutionResult(null, true, awaitLogs(logsFuture));
            }
            return new DockerExecutionResult(process.exitValue(), false, awaitLogs(logsFuture));
        } finally {
            removeContainer(containerName);
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    List<String> dockerRunCommand(
            UUID executionId,
            String containerName,
            String suite,
            String baseUrl,
            Path tests,
            Path resources,
            Path results
    ) {
        List<String> command = new ArrayList<>(List.of(
                "docker", "run", "--rm", "--name", containerName,
                "--network", properties.getDockerNetwork(),
                "--user", "1000:1000",
                "--read-only",
                "--cap-drop", "ALL",
                "--security-opt", "no-new-privileges",
                "--pids-limit", "256",
                "--cpus", "1.5",
                "--memory", "1g",
                "--shm-size", "512m",
                "--tmpfs", "/tmp:rw,noexec,nosuid,size=128m",
                "--env", "BASE_URL=" + baseUrl,
                "--env", "BROWSER=" + properties.getBrowser(),
                "--env", "HEADLESS=" + properties.isHeadless(),
                "--mount", suitesMount(tests),
                "--mount", resourcesMount(resources),
                "--mount", resultsMount(results),
                "--workdir", "/tests/specs",
                "--entrypoint", "robot",
                properties.getImage(),
                "--outputdir", resultsOutputDirectory(executionId),
                "--output", "output.xml",
                "--log", "log.html",
                "--report", "report.html",
                "/tests/specs/" + suite
        ));
        return List.copyOf(command);
    }

    private String bindMount(Path source, String target, boolean readOnly) {
        return "type=bind,source=" + source.toAbsolutePath().normalize()
                + ",target=" + target + (readOnly ? ",readonly" : "");
    }

    private String suitesMount(Path tests) {
        return volumeOrBindMount(properties.getSuitesVolume(), tests, "/tests/specs", true);
    }

    private String resourcesMount(Path resources) {
        return volumeOrBindMount(properties.getResourcesVolume(), resources, "/tests/resources", true);
    }

    private String resultsMount(Path results) {
        if (hasText(properties.getResultsVolume())) {
            return "type=volume,source=" + properties.getResultsVolume() + ",target=/results-root";
        }
        return bindMount(results, "/results", false);
    }

    private String volumeOrBindMount(String volume, Path path, String target, boolean readOnly) {
        if (hasText(volume)) {
            return "type=volume,source=" + volume + ",target=" + target
                    + (readOnly ? ",readonly" : "");
        }
        return bindMount(path, target, readOnly);
    }

    private String resultsOutputDirectory(UUID executionId) {
        return hasText(properties.getResultsVolume())
                ? "/results-root/" + executionId
                : "/results";
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private void stopContainer(String containerName) {
        runCleanupCommand(List.of("docker", "stop", "--time", "5", containerName));
    }

    private void removeContainer(String containerName) {
        runCleanupCommand(List.of("docker", "rm", "--force", containerName));
    }

    private void runCleanupCommand(List<String> command) {
        try {
            Process cleanup = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();
            cleanup.waitFor(10, TimeUnit.SECONDS);
            if (cleanup.isAlive()) {
                cleanup.destroyForcibly();
            }
        } catch (IOException exception) {
            // Le résultat principal conservera l'erreur de lancement Docker.
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private String awaitLogs(CompletableFuture<String> logsFuture) {
        try {
            return logsFuture.get(10, TimeUnit.SECONDS);
        } catch (Exception exception) {
            return "Logs Docker indisponibles";
        }
    }

    private String readBounded(InputStream inputStream, int maximumBytes) {
        try (inputStream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            boolean truncated = false;
            while ((read = inputStream.read(buffer)) != -1) {
                int remaining = maximumBytes - output.size();
                if (remaining > 0) {
                    output.write(buffer, 0, Math.min(read, remaining));
                }
                if (read > remaining) {
                    truncated = true;
                }
            }
            String logs = output.toString(StandardCharsets.UTF_8);
            return truncated ? logs + System.lineSeparator() + "[logs tronques]" : logs;
        } catch (IOException exception) {
            return "Logs Docker indisponibles";
        }
    }
}
