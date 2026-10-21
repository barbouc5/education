package com.scholarmba.robotrunner.docker;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.model.ResourceVerificationReport;
import com.scholarmba.robotrunner.model.ResourceVerificationRequest;
import com.scholarmba.robotrunner.service.ResourceVerificationUnavailableException;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
public class DockerResourceVerifier {
    private static final String SCRIPT = "/opt/edupilot/verify_robot_resources.py";
    private final RobotRunnerProperties properties;
    private final ObjectMapper objectMapper;
    public DockerResourceVerifier(RobotRunnerProperties properties, ObjectMapper objectMapper) {
        this.properties = properties; this.objectMapper = objectMapper;
    }
    public ResourceVerificationReport verify(ResourceVerificationRequest request) {
        String name = "edupilot-resource-verify-" + UUID.randomUUID(); Process process = null;
        try {
            process = new ProcessBuilder(dockerRunCommand(name)).redirectErrorStream(true).start();
            process.getOutputStream().write(objectMapper.writeValueAsBytes(request)); process.getOutputStream().close();
            boolean finished = process.waitFor(Math.min(properties.getTimeout().toSeconds(), 60), TimeUnit.SECONDS);
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!finished) { stop(name); throw unavailable("Verification physique expiree"); }
            if (process.exitValue() != 0) throw unavailable("Le verificateur Robot n'a pas produit de rapport valide");
            return objectMapper.readValue(output, ResourceVerificationReport.class);
        } catch (IOException exception) { throw unavailable("Le conteneur de verification Robot est indisponible");
        } catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw unavailable("Verification physique interrompue");
        } finally { remove(name); if (process != null && process.isAlive()) process.destroyForcibly(); }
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
    private String resourcesMount(Path resources) {
        if (properties.getResourcesVolume() != null && !properties.getResourcesVolume().isBlank())
            return "type=volume,source=" + properties.getResourcesVolume() + ",target=/catalog/resources,readonly";
        return "type=bind,source=" + resources + ",target=/catalog/resources,readonly";
    }
    private void stop(String name) { cleanup(List.of("docker", "stop", "--time", "2", name)); }
    private void remove(String name) { cleanup(List.of("docker", "rm", "--force", name)); }
    private void cleanup(List<String> command) { try { new ProcessBuilder(command).redirectErrorStream(true).start().waitFor(5, TimeUnit.SECONDS); } catch (Exception ignored) { } }
    private ResourceVerificationUnavailableException unavailable(String message) { return new ResourceVerificationUnavailableException(message); }
}
