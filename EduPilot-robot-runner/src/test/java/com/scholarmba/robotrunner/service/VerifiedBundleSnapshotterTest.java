package com.scholarmba.robotrunner.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.model.VerifiedExecutionBundle;
import com.scholarmba.robotrunner.model.VerifiedExecutionRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.DirectoryStream;
import java.nio.file.AccessDeniedException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Iterator;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VerifiedBundleSnapshotterTest {
    @TempDir Path root;
    private Path tests;
    private Path resources;
    private RobotRunnerProperties properties;
    private ObjectMapper json;

    @BeforeEach
    void setUp() throws Exception {
        tests = Files.createDirectories(root.resolve("tests"));
        resources = Files.createDirectories(root.resolve("resources"));
        properties = new RobotRunnerProperties();
        properties.setE2eDirectory(root);
        properties.setVerifiedMaxBundleBytes(1024);
        json = new ObjectMapper().findAndRegisterModules();
    }

    @Test
    void capturesExactSuiteAndResourcesBeforeTheyCanBeMutated() throws Exception {
        byte[] suite = "*** Settings ***\nResource    ../resources/common.robot\n".getBytes(StandardCharsets.UTF_8);
        byte[] resource = "*** Keywords ***\nSafe\n    No Operation\n".getBytes(StandardCharsets.UTF_8);
        Files.write(tests.resolve("scenario.robot"), suite);
        Files.write(resources.resolve("common.robot"), resource);

        byte[] snapshot = snapshotter().capture(request("scenario.robot", suite,
                List.of(new VerifiedExecutionRequest.ResourceExpectation("common.robot", sha(resource)))));
        Files.writeString(tests.resolve("scenario.robot"), "substituted");
        Files.writeString(resources.resolve("common.robot"), "substituted");

        VerifiedExecutionBundle bundle = json.readValue(snapshot, VerifiedExecutionBundle.class);
        assertThat(java.util.Base64.getDecoder().decode(bundle.suite().base64Content())).isEqualTo(suite);
        assertThat(java.util.Base64.getDecoder().decode(bundle.resources().getFirst().base64Content())).isEqualTo(resource);
    }

    @Test
    void resolvesPublishedScenarioBasenameAgainstTestsRootAndResourceAgainstResourcesRoot() throws Exception {
        String suiteReference = "scenario-e1d56d4c6a3140048181cc9fc8a4f9de.robot";
        byte[] suite = ("*** Settings ***\n"
                + "Resource    ../resources/common.robot\n"
                + "Test Setup    Ouvrir le navigateur\n"
                + "Test Teardown    Fermer le navigateur avec diagnostic\n\n"
                + "*** Test Cases ***\n"
                + "Ouvrir l'application EduPilot\n"
                + "    Aller a la page EduPilot    /eleves\n"
                + "    Verifier le shell EduPilot\n").getBytes(StandardCharsets.UTF_8);
        byte[] resource = "*** Keywords ***\nSafe\n    No Operation\n".getBytes(StandardCharsets.UTF_8);
        assertThat(suite).hasSize(265);
        assertThat(sha(suite)).isEqualTo("c3d108e8f54a497ff026ad40afcfff58acb20accaec66f2b3867df7e7c3cb4ea");
        Files.write(tests.resolve(suiteReference), suite);
        Files.write(resources.resolve("common.robot"), resource);

        byte[] serialized = snapshotter().capture(new VerifiedExecutionRequest(1, UUID.randomUUID(),
                Instant.now(), Instant.now().plusSeconds(20), suiteReference, sha(suite), suite.length,
                List.of(new VerifiedExecutionRequest.ResourceExpectation("common.robot", sha(resource))),
                "sha256:" + "f".repeat(64), "http://web", "a".repeat(64)));

        VerifiedExecutionBundle bundle = json.readValue(serialized, VerifiedExecutionBundle.class);
        assertThat(bundle.suite().path()).isEqualTo(suiteReference);
        assertThat(bundle.resources()).extracting(VerifiedExecutionBundle.FileEntry::path)
                .containsExactly("common.robot");
        assertThat(java.util.Base64.getDecoder().decode(bundle.suite().base64Content())).isEqualTo(suite);
        assertThat(java.util.Base64.getDecoder().decode(bundle.resources().getFirst().base64Content())).isEqualTo(resource);
    }

    @Test
    void rejectsSubstitutionMissingDuplicateTraversalAndOversize() throws Exception {
        byte[] suite = "suite".getBytes(StandardCharsets.UTF_8);
        byte[] resource = "resource".getBytes(StandardCharsets.UTF_8);
        Files.write(tests.resolve("scenario.robot"), suite);
        Files.write(resources.resolve("common.robot"), resource);

        assertThatThrownBy(() -> snapshotter().capture(request("scenario.robot", "other".getBytes(),
                List.of(new VerifiedExecutionRequest.ResourceExpectation("common.robot", sha(resource))))))
                .isInstanceOfSatisfying(VerifiedBundleException.class, exception -> {
                    assertThat(exception.stage()).isEqualTo("suite_capture");
                    assertThat(exception.reasonCode()).isEqualTo("FILE_DIGEST_MISMATCH");
                });
        assertThatThrownBy(() -> snapshotter().capture(request("scenario.robot", suite,
                List.of(new VerifiedExecutionRequest.ResourceExpectation("missing.robot", sha(resource))))))
                .isInstanceOfSatisfying(VerifiedBundleException.class,
                        exception -> assertThat(exception.reasonCode()).isEqualTo("FILE_NOT_FOUND"));
        assertThatThrownBy(() -> snapshotter().capture(request("scenario.robot", suite, List.of(
                new VerifiedExecutionRequest.ResourceExpectation("common.robot", sha(resource)),
                new VerifiedExecutionRequest.ResourceExpectation("common.robot", sha(resource))))))
                .isInstanceOf(VerifiedBundleException.class);
        assertThatThrownBy(() -> snapshotter().capture(request("../scenario.robot", suite,
                List.of(new VerifiedExecutionRequest.ResourceExpectation("common.robot", sha(resource))))))
                .isInstanceOfSatisfying(VerifiedBundleException.class,
                        exception -> assertThat(exception.reasonCode()).isEqualTo("INVALID_RELATIVE_PATH"));

        properties.setVerifiedMaxBundleBytes(6);
        assertThatThrownBy(() -> snapshotter().capture(request("scenario.robot", suite,
                List.of(new VerifiedExecutionRequest.ResourceExpectation("common.robot", sha(resource))))))
                .isInstanceOf(VerifiedBundleException.class);
    }

    @Test
    void rejectsSymlinksAndInterruptedPreparation() throws Exception {
        byte[] suite = "suite".getBytes(StandardCharsets.UTF_8);
        byte[] resource = "resource".getBytes(StandardCharsets.UTF_8);
        Files.write(tests.resolve("scenario.robot"), suite);
        Path actual = Files.write(resources.resolve("actual.robot"), resource);
        try {
            Files.createSymbolicLink(resources.resolve("common.robot"), actual.getFileName());
            assertThatThrownBy(() -> snapshotter().capture(request("scenario.robot", suite,
                    List.of(new VerifiedExecutionRequest.ResourceExpectation("common.robot", sha(resource))))))
                    .isInstanceOfSatisfying(VerifiedBundleException.class,
                            exception -> assertThat(exception.reasonCode()).isEqualTo("SYMBOLIC_LINK_FORBIDDEN"));
        } catch (UnsupportedOperationException ignored) { }

        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> snapshotter().capture(request("scenario.robot", suite,
                    List.of(new VerifiedExecutionRequest.ResourceExpectation("actual.robot", sha(resource))))))
                    .isInstanceOf(VerifiedBundleException.class);
        } finally {
            Thread.interrupted();
        }
    }

    private VerifiedBundleSnapshotter snapshotter() { return new VerifiedBundleSnapshotter(properties, json); }

    @Test
    void rejectsResourceMutationAbsolutePathsDeepPathsAndMissingSuite() throws Exception {
        byte[] suite = "suite".getBytes(StandardCharsets.UTF_8);
        byte[] resource = "resource".getBytes(StandardCharsets.UTF_8);
        Files.write(tests.resolve("scenario.robot"), suite);
        Files.writeString(resources.resolve("common.robot"), "mutated");
        assertThatThrownBy(() -> snapshotter().capture(request("scenario.robot", suite,
                List.of(new VerifiedExecutionRequest.ResourceExpectation("common.robot", sha(resource))))))
                .isInstanceOf(VerifiedBundleException.class);
        for (String path : List.of("/common.robot", "../common.robot", "a//common.robot", "a/./common.robot", "a/../common.robot")) {
            assertThatThrownBy(() -> snapshotter().capture(request("scenario.robot", suite,
                    List.of(new VerifiedExecutionRequest.ResourceExpectation(path, sha(resource))))))
                    .isInstanceOf(VerifiedBundleException.class);
        }
        properties.setVerifiedMaxPathDepth(1);
        assertThatThrownBy(() -> snapshotter().capture(request("scenario.robot", suite,
                List.of(new VerifiedExecutionRequest.ResourceExpectation("nested/common.robot", sha(resource))))))
                .isInstanceOfSatisfying(VerifiedBundleException.class,
                        exception -> assertThat(exception.reasonCode()).isEqualTo("INVALID_RELATIVE_PATH"));
        Files.delete(tests.resolve("scenario.robot"));
        assertThatThrownBy(() -> snapshotter().capture(request("scenario.robot", suite, List.of())))
                .isInstanceOfSatisfying(VerifiedBundleException.class,
                        exception -> assertThat(exception.reasonCode()).isEqualTo("FILE_NOT_FOUND"));
    }

    @Test
    void opensSecureDescriptorsAtTheMountedRootsInsteadOfTheFilesystemRoot() throws Exception {
        byte[] suite = "suite".getBytes(StandardCharsets.UTF_8);
        Files.write(tests.resolve("scenario.robot"), suite);
        AtomicReference<Path> firstOpenedRoot = new AtomicReference<>();
        VerifiedBundleSnapshotter.DirectoryStreamOpener opener = path -> {
            firstOpenedRoot.compareAndSet(null, path);
            return Files.newDirectoryStream(path);
        };

        var snapshotter = new VerifiedBundleSnapshotter(properties, json, java.time.Clock.systemUTC(), opener);
        snapshotter.capture(request("scenario.robot", suite, List.of()));

        assertThat(firstOpenedRoot.get()).isEqualTo(tests.toRealPath());
        assertThat(firstOpenedRoot.get()).isNotEqualTo(tests.getRoot());
    }

    @Test
    void distinguishesUnsupportedSecureStreamsAndPermissionDenials() throws Exception {
        byte[] suite = "suite".getBytes(StandardCharsets.UTF_8);
        Files.write(tests.resolve("scenario.robot"), suite);
        VerifiedBundleSnapshotter.DirectoryStreamOpener unsupported = path -> {
            DirectoryStream<Path> delegate = Files.newDirectoryStream(path);
            return new DirectoryStream<>() {
                @Override public Iterator<Path> iterator() { return delegate.iterator(); }
                @Override public void close() throws java.io.IOException { delegate.close(); }
            };
        };
        assertThatThrownBy(() -> new VerifiedBundleSnapshotter(properties, json, java.time.Clock.systemUTC(), unsupported)
                .capture(request("scenario.robot", suite, List.of())))
                .isInstanceOfSatisfying(VerifiedBundleException.class, exception -> {
                    assertThat(exception.reasonCode()).isEqualTo("SECURE_FILESYSTEM_UNAVAILABLE");
                    assertThat(exception.getCause()).isInstanceOf(UnsupportedOperationException.class);
                });

        VerifiedBundleSnapshotter.DirectoryStreamOpener denied = path -> {
            throw new AccessDeniedException(path.toString());
        };
        assertThatThrownBy(() -> new VerifiedBundleSnapshotter(properties, json, java.time.Clock.systemUTC(), denied)
                .capture(request("scenario.robot", suite, List.of())))
                .isInstanceOfSatisfying(VerifiedBundleException.class, exception ->
                        assertThat(exception.reasonCode()).isEqualTo("FILE_PERMISSION_DENIED"));
    }

    @Test
    void rejectsDirectoryLinksFileCountAndPreparationTimeout() throws Exception {
        byte[] suite = "suite".getBytes(StandardCharsets.UTF_8);
        byte[] resource = "resource".getBytes(StandardCharsets.UTF_8);
        Files.write(tests.resolve("scenario.robot"), suite);
        Path actual = Files.createDirectory(root.resolve("actual"));
        Files.write(actual.resolve("common.robot"), resource);
        Files.createSymbolicLink(resources.resolve("nested"), actual);
        assertThatThrownBy(() -> snapshotter().capture(request("scenario.robot", suite,
                List.of(new VerifiedExecutionRequest.ResourceExpectation("nested/common.robot", sha(resource))))))
                .isInstanceOfSatisfying(VerifiedBundleException.class,
                        exception -> assertThat(exception.reasonCode()).isEqualTo("SYMBOLIC_LINK_FORBIDDEN"));
        properties.setVerifiedMaxResources(0);
        assertThatThrownBy(() -> snapshotter().capture(request("scenario.robot", suite,
                List.of(new VerifiedExecutionRequest.ResourceExpectation("common.robot", sha(resource))))))
                .isInstanceOf(VerifiedBundleException.class);
        properties.setVerifiedPreparationTimeout(java.time.Duration.ZERO);
        assertThatThrownBy(() -> snapshotter().capture(request("scenario.robot", suite, List.of())))
                .isInstanceOf(VerifiedBundleException.class);
    }
    private VerifiedExecutionRequest request(String suiteName, byte[] suite, List<VerifiedExecutionRequest.ResourceExpectation> expectations) {
        return new VerifiedExecutionRequest(1, UUID.randomUUID(), Instant.now(), Instant.now().plusSeconds(10),
                suiteName, sha(suite), suite.length, expectations, "sha256:" + "f".repeat(64),
                "http://web", "a".repeat(64));
    }
    private static String sha(byte[] value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); }
        catch (Exception exception) { throw new IllegalStateException(exception); }
    }
}
