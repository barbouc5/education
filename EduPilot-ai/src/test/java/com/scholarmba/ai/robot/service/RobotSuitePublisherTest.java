package com.scholarmba.ai.robot.service;

import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.exception.RobotSuitePublicationException;
import com.scholarmba.ai.robot.execution.config.RobotRunnerProperties;
import com.scholarmba.ai.robot.model.GeneratedRobotScenario;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotStep;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class RobotSuitePublisherTest {

    private static final String SOURCE = "*** Test Cases ***\nScenario\n    No Operation\n";

    @Test void stablePublicationReusesExactUtf8BytesWithoutRenaming() throws Exception {
        var source = new GeneratedRobotScenario("stable.robot", SOURCE + "# élève\r\n");
        var one = publisher(temporaryDirectory).publishStable(source);
        var two = publisher(temporaryDirectory).publishStable(source);
        assertThat(two).isEqualTo(one);
        assertThat(Files.readAllBytes(temporaryDirectory.resolve(one.fileName())))
                .isEqualTo(source.robotSource().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(one.sha256()).isEqualTo(sha256(source.robotSource()));
        assertThat(one.byteSize()).isEqualTo(source.robotSource().getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
    }
    @Test void stablePublicationRejectsDifferentContentAndPreservesIt() throws Exception {
        Files.writeString(temporaryDirectory.resolve("stable.robot"), "existing");
        assertThatThrownBy(() -> publisher(temporaryDirectory).publishStable(generated("stable.robot")))
                .isInstanceOf(com.scholarmba.ai.robot.exception.RobotSuiteContentConflictException.class);
        assertThat(Files.readString(temporaryDirectory.resolve("stable.robot"))).isEqualTo("existing");
        assertThat(temporaryDirectory.resolve("stable-2.robot")).doesNotExist();
    }
    @Test void stablePublicationRequiresIdenticalLineEndings() throws Exception {
        Files.writeString(temporaryDirectory.resolve("stable.robot"), SOURCE.replace("\n", "\r\n"));
        assertThatThrownBy(() -> publisher(temporaryDirectory).publishStable(generated("stable.robot")))
                .isInstanceOf(com.scholarmba.ai.robot.exception.RobotSuiteContentConflictException.class);
    }
    @Test void stablePublicationRefusesUnsupportedAtomicMoveWithoutFallback() {
        var publisher = failingPublisher(new AtomicMoveNotSupportedException("source", "target", "unsupported"));
        assertThatThrownBy(() -> publisher.publishStable(generated("stable.robot"))).isInstanceOf(RobotSuitePublicationException.class);
        assertThat(temporaryDirectory.resolve("stable.robot")).doesNotExist(); assertThat(temporaryFiles()).isEmpty();
    }
    @Test void separatePublisherInstancesConvergeWhenPublishingConcurrently() throws Exception {
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            var start = new java.util.concurrent.CountDownLatch(1);
            var results = new java.util.ArrayList<java.util.concurrent.Future<com.scholarmba.ai.robot.model.PublishedRobotSuite>>();
            for (int i = 0; i < 4; i++) results.add(pool.submit(() -> { start.await(); return publisher(temporaryDirectory).publishStable(generated("stable.robot")); }));
            start.countDown();
            var one = results.getFirst().get(15, java.util.concurrent.TimeUnit.SECONDS);
            for (var result : results) assertThat(result.get(15, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(one);
        }
        assertThat(temporaryFiles()).isEmpty();
    }
    @Test void separateJvmProcessesCannotOverwriteIncompatibleStableContent() throws Exception {
        var javaExecutable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var cp = System.getProperty("java.class.path");
        var one = new ProcessBuilder(javaExecutable, "-cp", cp, PublisherProcess.class.getName(), temporaryDirectory.toString(), "first").redirectErrorStream(true).start();
        var two = new ProcessBuilder(javaExecutable, "-cp", cp, PublisherProcess.class.getName(), temporaryDirectory.toString(), "second").redirectErrorStream(true).start();
        assertThat(one.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(two.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(java.util.List.of(one.exitValue(), two.exitValue())).containsExactlyInAnyOrder(0, 3);
        assertThat(Files.readString(temporaryDirectory.resolve("shared.robot"))).isIn("first", "second");
    }
    public static class PublisherProcess {
        public static void main(String[] args) {
            var properties = new RobotRunnerProperties(); properties.setTestsDirectory(Path.of(args[0]));
            try { new RobotSuitePublisher(properties).publishStable(new GeneratedRobotScenario("shared.robot", args[1])); }
            catch (com.scholarmba.ai.robot.exception.RobotSuiteContentConflictException e) { System.exit(3); }
        }
    }

    @TempDir
    Path temporaryDirectory;

    @Test
    void publishesIdenticalContentInConfiguredDirectory() throws Exception {
        RobotSuitePublisher publisher = publisher(temporaryDirectory);

        var published = publisher.publish(generated("scenario.robot"));

        assertThat(published.fileName()).isEqualTo("scenario.robot");
        assertThat(Files.readString(temporaryDirectory.resolve(published.fileName()))).isEqualTo(SOURCE);
        assertThat(temporaryFiles()).isEmpty();
    }

    @Test
    void publishesSuiteReadableByTheUnprivilegedRobotUser() throws Exception {
        assumeTrue(supportsPosixPermissions(temporaryDirectory), "Permissions POSIX non disponibles");

        var published = publisher(temporaryDirectory).publish(generated("scenario.robot"));

        assertThat(Files.getPosixFilePermissions(temporaryDirectory.resolve(published.fileName())))
                .isEqualTo(PosixFilePermissions.fromString("rw-r--r--"));
    }

    @Test
    void makesPublicationDirectoryTraversableWithoutWorldWritePermission() throws Exception {
        assumeTrue(supportsPosixPermissions(temporaryDirectory), "Permissions POSIX non disponibles");
        Files.setPosixFilePermissions(temporaryDirectory, PosixFilePermissions.fromString("rwx------"));

        publisher(temporaryDirectory).publish(generated("scenario.robot"));

        assertThat(Files.getPosixFilePermissions(temporaryDirectory))
                .isEqualTo(PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    @Test
    void publishesTheExactOutputOfTheDeterministicGenerator() throws Exception {
        RobotFileGenerator generator = new RobotFileGenerator(RobotTestFixtures.validator());
        GeneratedRobotScenario generated = generator.generate(new RobotPlan(
                "1.0",
                "Scenario publie",
                List.of(new RobotStep("Aller a la page EduPilot", List.of("/eleves")))
        ), RobotTestFixtures.catalogSnapshot());

        var published = publisher(temporaryDirectory).publish(generated);

        assertThat(published.fileName()).isEqualTo(generated.fileName());
        assertThat(Files.readString(temporaryDirectory.resolve(published.fileName()))).isEqualTo(generated.robotSource());
    }

    @Test
    void rejectsInvalidTraversalAndAbsoluteNames() {
        RobotSuitePublisher publisher = publisher(temporaryDirectory);

        for (String name : new String[]{"../scenario.robot", "sub/scenario.robot", "C:\\scenario.robot",
                temporaryDirectory.resolve("scenario.robot").toString(), "scenario.txt", "Scenario.robot",
                "../«cours».robot", "«cours».robot", "“cours”.robot", "vérifier.robot", "sub\\scenario.robot",
                "scenario.robot\n", "scenario\u0000.robot"}) {
            assertThatThrownBy(() -> publisher.publish(generated(name)))
                    .isInstanceOf(RobotSuitePublicationException.class);
        }
        assertThat(temporaryDirectory).isEmptyDirectory();
    }

    @Test
    void resolvesCollisionWithoutOverwritingExistingFile() throws Exception {
        Path existing = temporaryDirectory.resolve("scenario.robot");
        Files.writeString(existing, "historique");
        RobotSuitePublisher publisher = publisher(temporaryDirectory);

        var published = publisher.publish(generated("scenario.robot"));

        assertThat(published.fileName()).isEqualTo("scenario-2.robot");
        assertThat(Files.readString(existing)).isEqualTo("historique");
        assertThat(Files.readString(temporaryDirectory.resolve(published.fileName()))).isEqualTo(SOURCE);
    }

    @Test
    void rejectsInaccessiblePublicationDirectory() throws Exception {
        Path regularFile = temporaryDirectory.resolve("not-a-directory");
        Files.writeString(regularFile, "content");

        assertThatThrownBy(() -> publisher(regularFile).publish(generated("scenario.robot")))
                .isInstanceOf(RobotSuitePublicationException.class)
                .hasMessageContaining("inaccessible");
    }

    @Test
    void rejectsSymbolicPublicationRoot() throws Exception {
        Path actual = temporaryDirectory.resolve("actual");
        Files.createDirectory(actual);
        Path link = temporaryDirectory.resolve("link");
        try {
            Files.createSymbolicLink(link, actual);
        } catch (UnsupportedOperationException | IOException exception) {
            assumeTrue(false, "Liens symboliques non disponibles dans cet environnement");
        }

        assertThatThrownBy(() -> publisher(link).publish(generated("scenario.robot")))
                .isInstanceOf(RobotSuitePublicationException.class)
                .hasMessageContaining("non sur");
        assertThat(actual).isEmptyDirectory();
    }

    @Test
    void preservesExistingSymbolicTargetByChoosingAnotherName() throws Exception {
        Path original = temporaryDirectory.resolve("original.robot");
        Files.writeString(original, "historique");
        Path link = temporaryDirectory.resolve("scenario.robot");
        try {
            Files.createSymbolicLink(link, original.getFileName());
        } catch (UnsupportedOperationException | IOException exception) {
            assumeTrue(false, "Liens symboliques non disponibles dans cet environnement");
        }

        var published = publisher(temporaryDirectory).publish(generated("scenario.robot"));

        assertThat(published.fileName()).isEqualTo("scenario-2.robot");
        assertThat(Files.readString(original)).isEqualTo("historique");
        assertThat(Files.isSymbolicLink(link)).isTrue();
    }

    @Test
    void failsWhenAtomicMoveIsUnsupportedAndCleansTemporaryFile() {
        RobotSuitePublisher publisher = failingPublisher(
                new AtomicMoveNotSupportedException("source", "target", "unsupported")
        );

        assertThatThrownBy(() -> publisher.publish(generated("scenario.robot")))
                .isInstanceOf(RobotSuitePublicationException.class)
                .hasMessageContaining("atomique");
        assertThat(temporaryFiles()).isEmpty();
        assertThat(temporaryDirectory.resolve("scenario.robot")).doesNotExist();
    }

    @Test
    void reportsWriteRefusalCleansTemporaryFileAndPreservesExistingFiles() throws Exception {
        Path existing = temporaryDirectory.resolve("historique.robot");
        Files.writeString(existing, "historique");
        RobotSuitePublisher publisher = failingPublisher(new AccessDeniedException("target"));

        assertThatThrownBy(() -> publisher.publish(generated("scenario.robot")))
                .isInstanceOf(RobotSuitePublicationException.class)
                .hasMessageContaining("impossible");
        assertThat(temporaryFiles()).isEmpty();
        assertThat(Files.readString(existing)).isEqualTo("historique");
    }

    private RobotSuitePublisher publisher(Path directory) {
        RobotRunnerProperties properties = new RobotRunnerProperties();
        properties.setTestsDirectory(directory);
        return new RobotSuitePublisher(properties);
    }

    private RobotSuitePublisher failingPublisher(IOException failure) {
        RobotRunnerProperties properties = new RobotRunnerProperties();
        properties.setTestsDirectory(temporaryDirectory);
        return new RobotSuitePublisher(properties) {
            @Override
            void moveAtomically(Path source, Path target) throws IOException {
                throw failure;
            }
        };
    }

    private GeneratedRobotScenario generated(String fileName) {
        return new GeneratedRobotScenario(fileName, SOURCE);
    }

    private java.util.List<Path> temporaryFiles() {
        try (var files = Files.list(temporaryDirectory)) {
            return files.filter(path -> path.getFileName().toString().startsWith(".edupilot-robot-"))
                    .toList();
        } catch (IOException exception) {
            throw new AssertionError(exception);
        }
    }

    private boolean supportsPosixPermissions(Path path) throws IOException {
        return Files.getFileStore(path).supportsFileAttributeView(PosixFileAttributeView.class);
    }

    private String sha256(String source) throws Exception {
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
}
