package com.scholarmba.robotrunner.docker;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.model.ResourceVerificationReport;
import com.scholarmba.robotrunner.model.ResourceVerificationRequest;
import com.scholarmba.robotrunner.service.ResourceVerificationUnavailableException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Component
public class DockerResourceVerifier {
    private static final String SCRIPT = "/opt/edupilot/verify_robot_resources.py";
    private static final Pattern SHA256 = Pattern.compile("sha256:[0-9a-f]{64}");
    private static final int MAX_CAPTURED_OUTPUT = 1_048_576;
    private final RobotRunnerProperties properties;
    private final ObjectMapper objectMapper;
    private final DockerCommandExecutor commandExecutor;

    @Autowired
    public DockerResourceVerifier(RobotRunnerProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, DockerResourceVerifier::executeDockerCommand);
    }

    DockerResourceVerifier(RobotRunnerProperties properties, ObjectMapper objectMapper,
                           DockerCommandExecutor commandExecutor) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.commandExecutor = commandExecutor;
    }

    public ResourceVerificationReport verify(ResourceVerificationRequest request) {
        String name = "edupilot-resource-verify-" + UUID.randomUUID();
        boolean dockerRunAttempted = false;
        try {
            requirePinnedImage();
            byte[] input;
            try {
                input = objectMapper.writeValueAsBytes(request);
            } catch (IOException exception) {
                throw unavailable("request_serialization", "manifest_serialization_failed",
                        "Cannot serialize physical verification manifest", exception, null);
            }

            DockerCommandResult result;
            try {
                List<String> command = dockerRunCommand(name);
                dockerRunAttempted = true;
                result = commandExecutor.execute(command, input,
                        Math.min(properties.getTimeout().toSeconds(), 60));
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw unavailable("docker_process", "verification_interrupted",
                        "Physical resource verification was interrupted", exception, null);
            } catch (IOException exception) {
                throw unavailable("docker_process", "docker_cli_or_io_failure",
                        "Docker resource verification process failed", exception, null);
            }

            if (result.timedOut()) {
                stop(name);
                throw unavailable("docker_container", "verification_timeout",
                        "Physical resource verification exceeded its time limit", null, null);
            }
            if (result.exitCode() != 0) {
                String reason = classifyDockerFailure(result.output());
                throw unavailable("docker_container", reason,
                        "Docker resource verification container exited unsuccessfully", null, result.exitCode());
            }
            try {
                ResourceVerificationReport report = objectMapper.readValue(result.output(), ResourceVerificationReport.class);
                if (report == null) {
                    throw unavailable("verification_report", "empty_report", "Docker verifier returned an empty report", null, 0);
                }
                return report;
            } catch (IOException exception) {
                throw unavailable("verification_report", "report_deserialization_failed",
                        "Docker verifier returned an invalid report", exception, 0);
            }
        } finally {
            if (dockerRunAttempted) remove(name);
        }
    }

    List<String> dockerRunCommand(String name) {
        Path resources = properties.getE2eDirectory().toAbsolutePath().normalize().resolve("resources");
        List<String> command = new ArrayList<>(List.of("docker", "run", "--rm", "-i", "--name", name,
                "--network", "none", "--user", "1000:1000", "--read-only", "--cap-drop", "ALL",
                "--security-opt", "no-new-privileges", "--pids-limit", "64", "--cpus", "0.5", "--memory", "256m",
                "--tmpfs", "/tmp:rw,noexec,nosuid,size=32m", "--mount", resourcesMount(resources),
                "--workdir", "/catalog", "--entrypoint", "python3", properties.getImage(), SCRIPT));
        return List.copyOf(command);
    }

    private void requirePinnedImage() {
        String digest = properties.getImageDigest();
        String image = properties.getImage();
        if (digest == null || !SHA256.matcher(digest).matches() || image == null || !image.endsWith("@" + digest)) {
            throw unavailable("image_resolution", "image_reference_digest_mismatch",
                    "Physical verification image reference does not match the configured certified digest", null, null);
        }
    }

    static String classifyDockerFailure(String output) {
        String text = output == null ? "" : output.toLowerCase(java.util.Locale.ROOT);
        if (text.contains("no space left on device")) return "docker_storage_exhausted";
        if (text.contains("permission denied") || text.contains("operation not permitted")) return "docker_permission_denied";
        if (text.contains("cannot connect to the docker daemon") || text.contains("error during connect")) return "docker_daemon_unavailable";
        if (text.contains("pull access denied") || text.contains("manifest unknown") || text.contains("no such image")) return "docker_image_unavailable";
        if (text.contains("invalid mount config") || text.contains("mounts denied") || text.contains("bind source path does not exist")) return "docker_mount_invalid";
        if (text.contains("out of memory") || text.contains("memory limit") || text.contains("oomkilled")
                || text.contains("oom killed")) return "docker_resource_limit";
        return "docker_container_nonzero_exit";
    }

    private static DockerCommandResult executeDockerCommand(List<String> command, byte[] input, long timeoutSeconds)
            throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        FutureTask<Void> outputReader = new FutureTask<>(() -> {
            copyBounded(process.getInputStream(), captured, MAX_CAPTURED_OUTPUT);
            return null;
        });
        Thread reader = new Thread(outputReader, "robot-resource-verifier-output");
        reader.setDaemon(true);
        reader.start();
        try {
            process.getOutputStream().write(input);
            process.getOutputStream().close();
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(2, TimeUnit.SECONDS);
                reader.join(2_000);
                return new DockerCommandResult(-1, captured.toString(StandardCharsets.UTF_8), true);
            }
            reader.join(2_000);
            if (reader.isAlive()) {
                process.destroyForcibly();
                throw new IOException("Docker command output stream did not close");
            }
            outputReader.get();
            return new DockerCommandResult(process.exitValue(), captured.toString(StandardCharsets.UTF_8), false);
        } catch (IOException | InterruptedException | java.util.concurrent.ExecutionException exception) {
            process.destroyForcibly();
            if (exception instanceof IOException io) throw io;
            if (exception instanceof InterruptedException interrupted) throw interrupted;
            throw new IOException("Docker command output capture failed", exception);
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    private static void copyBounded(InputStream input, ByteArrayOutputStream output, int maximum) throws IOException {
        byte[] buffer = new byte[4096];
        int count;
        while ((count = input.read(buffer)) >= 0) {
            int remaining = maximum - output.size();
            if (remaining > 0) output.write(buffer, 0, Math.min(count, remaining));
        }
    }
    private String resourcesMount(Path resources) {
        if (properties.getResourcesVolume() != null && !properties.getResourcesVolume().isBlank())
            return "type=volume,source=" + properties.getResourcesVolume() + ",target=/catalog/resources,readonly";
        return "type=bind,source=" + resources + ",target=/catalog/resources,readonly";
    }
    private void stop(String name) { cleanup(List.of("docker", "stop", "--time", "2", name)); }
    private void remove(String name) { cleanup(List.of("docker", "rm", "--force", name)); }
    private void cleanup(List<String> command) {
        try {
            commandExecutor.execute(command, new byte[0], 5);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            // Cleanup must not replace the physical-verification result.
        }
    }
    private ResourceVerificationUnavailableException unavailable(String stage, String reason, String message,
                                                                  Throwable cause, Integer exitCode) {
        return new ResourceVerificationUnavailableException(stage, reason, message, cause, exitCode);
    }
}

@FunctionalInterface
interface DockerCommandExecutor {
    DockerCommandResult execute(List<String> command, byte[] input, long timeoutSeconds) throws IOException, InterruptedException;
}

record DockerCommandResult(int exitCode, String output, boolean timedOut) { }
