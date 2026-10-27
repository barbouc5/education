package com.scholarmba.robotrunner.docker;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.model.VerifiedExecutionBundle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Real isolated Docker proof for stdin -> full verification -> private tmpfs -> Robot execution. */
@EnabledIfSystemProperty(named = "edupilot.verified-docker", matches = "true")
class DockerVerifiedExecutionIntegrationTest {
    private Path results;
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void sharedResults() throws Exception {
        // Docker-outside-Docker needs an identical path in Maven's container and on the host.
        results = Files.createTempDirectory(Path.of("target").toAbsolutePath(), "verified-docker-");
    }

    @Test
    void executesValidBundleAndRejectsContainerSideSubstitution() throws Exception {
        RobotRunnerProperties properties = new RobotRunnerProperties();
        properties.setImage("edupilot-robot-framework@sha256:1e8bd923f73c202495f7710c1af52c90f8cb4b127189c817d01b9d6b3db7c83f");
        properties.setDockerNetwork("none");
        properties.setTimeout(Duration.ofMinutes(1));
        DockerRobotExecutor executor = new DockerRobotExecutor(properties);
        byte[] suite = "*** Settings ***\nResource    ../resources/common.robot\n*** Test Cases ***\nVerified\n    Safe\n"
                .getBytes(StandardCharsets.UTF_8);
        byte[] resource = "*** Keywords ***\nSafe\n    No Operation\n".getBytes(StandardCharsets.UTF_8);
        byte[] valid = json.writeValueAsBytes(new VerifiedExecutionBundle(1, entry("scenario.robot", suite),
                List.of(entry("common.robot", resource))));

        UUID accepted = UUID.randomUUID();
        writableResult(accepted);
        DockerExecutionResult result = executor.executeVerified(accepted, "scenario.robot", "http://web",
                results.resolve(accepted.toString()), valid);
        assertThat(result.timedOut()).isFalse();
        assertThat(result.exitCode()).withFailMessage(result.logs()).isZero();
        assertThat(results.resolve(accepted.toString()).resolve("output.xml")).isRegularFile();

        var altered = new VerifiedExecutionBundle.FileEntry("scenario.robot", sha(suite), suite.length,
                Base64.getEncoder().encodeToString("x".repeat(suite.length).getBytes(StandardCharsets.UTF_8)));
        byte[] invalid = json.writeValueAsBytes(new VerifiedExecutionBundle(1, altered,
                List.of(entry("common.robot", resource))));
        UUID rejected = UUID.randomUUID();
        writableResult(rejected);
        DockerExecutionResult rejectedResult = executor.executeVerified(rejected, "scenario.robot", "http://web",
                results.resolve(rejected.toString()), invalid);
        assertThat(rejectedResult.exitCode()).isEqualTo(DockerRobotExecutor.BUNDLE_VERIFICATION_EXIT_CODE);
        assertThat(results.resolve(rejected.toString()).resolve("output.xml")).doesNotExist();
    }

    private void writableResult(UUID id) throws Exception {
        Files.createDirectories(results.resolve(id.toString()));
        Files.setPosixFilePermissions(results.resolve(id.toString()),
                java.nio.file.attribute.PosixFilePermissions.fromString("rwxrwxrwx"));
    }

    @Test
    void importsActualCommonResourceFromBundleWithoutChangingCertifiedFile() throws Exception {
        RobotRunnerProperties properties = new RobotRunnerProperties();
        properties.setImage("edupilot-robot-framework@sha256:1e8bd923f73c202495f7710c1af52c90f8cb4b127189c817d01b9d6b3db7c83f");
        properties.setDockerNetwork("none");
        byte[] source = "*** Settings ***\nResource    ../resources/common.robot\n*** Test Cases ***\nImport only\n    No Operation\n".getBytes(StandardCharsets.UTF_8);
        byte[] common = Files.readAllBytes(Path.of("../EduPilot-web/e2e/resources/common.robot"));
        byte[] bundle = json.writeValueAsBytes(new VerifiedExecutionBundle(1, entry("scenario.robot", source),
                List.of(entry("common.robot", common))));
        UUID id = UUID.randomUUID();
        writableResult(id);
        var result = new DockerRobotExecutor(properties).executeVerified(id, "scenario.robot", "http://web",
                results.resolve(id.toString()), bundle);
        assertThat(result.exitCode()).withFailMessage(result.logs()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"absent", "incomplete", "oversize", "traversal", "absolute", "duplicate",
            "resource-substitution", "missing-dependency", "external-library", "dynamic-import", "variable-file", "expired"})
    void rejectsInvalidBundleBeforeRobotStarts(String attack) throws Exception {
        RobotRunnerProperties properties = new RobotRunnerProperties();
        properties.setImage("edupilot-robot-framework@sha256:1e8bd923f73c202495f7710c1af52c90f8cb4b127189c817d01b9d6b3db7c83f");
        properties.setDockerNetwork("none");
        properties.setVerifiedMaxBundleBytes(1024);
        byte[] source = "*** Settings ***\nResource    ../resources/common.robot\n*** Test Cases ***\nSafe\n    No Operation\n".getBytes(StandardCharsets.UTF_8);
        var resource = entry("common.robot", "*** Keywords ***\nSafe\n    No Operation\n".getBytes(StandardCharsets.UTF_8));
        var suite = entry("scenario.robot", source);
        List<VerifiedExecutionBundle.FileEntry> resources = List.of(resource);
        switch (attack) {
            case "oversize" -> suite = entry("scenario.robot", "x".repeat(1025).getBytes(StandardCharsets.UTF_8));
            case "traversal" -> suite = entry("../scenario.robot", source);
            case "absolute" -> suite = entry("/scenario.robot", source);
            case "duplicate" -> resources = List.of(resource, resource);
            case "resource-substitution" -> resources = List.of(new VerifiedExecutionBundle.FileEntry(
                    resource.path(), "0".repeat(64), resource.byteSize(), resource.base64Content()));
            case "missing-dependency" -> resources = List.of();
            case "external-library" -> suite = entry("scenario.robot", "*** Settings ***\nLibrary    /mutable/library.py\n".getBytes(StandardCharsets.UTF_8));
            case "dynamic-import" -> suite = entry("scenario.robot", "*** Test Cases ***\nUnsafe\n    Import Resource    mutable.robot\n".getBytes(StandardCharsets.UTF_8));
            case "variable-file" -> suite = entry("scenario.robot", "*** Settings ***\nVariables    /mutable/vars.py\n".getBytes(StandardCharsets.UTF_8));
            default -> { }
        }
        byte[] bundle = switch (attack) {
            case "absent" -> new byte[0];
            case "incomplete" -> "{\"schemaVersion\":1,\"resources\":[]}".getBytes(StandardCharsets.UTF_8);
            case "expired" -> json.writeValueAsBytes(new VerifiedExecutionBundle(1, suite, resources, 1L));
            default -> json.writeValueAsBytes(new VerifiedExecutionBundle(1, suite, resources));
        };
        UUID id = UUID.randomUUID();
        writableResult(id);
        var result = new DockerRobotExecutor(properties).executeVerified(id, "scenario.robot", "http://web",
                results.resolve(id.toString()), bundle);
        assertThat(result.exitCode()).withFailMessage(result.logs()).isEqualTo(DockerRobotExecutor.BUNDLE_VERIFICATION_EXIT_CODE);
        assertThat(results.resolve(id.toString()).resolve("output.xml")).doesNotExist();
    }

    private static VerifiedExecutionBundle.FileEntry entry(String path, byte[] content) {
        return new VerifiedExecutionBundle.FileEntry(path, sha(content), content.length,
                Base64.getEncoder().encodeToString(content));
    }
    private static String sha(byte[] value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); }
        catch (Exception exception) { throw new IllegalStateException(exception); }
    }
}
