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

    @TempDir
    Path temporaryDirectory;

    @Test
    void publishesIdenticalContentInConfiguredDirectory() throws Exception {
        RobotSuitePublisher publisher = publisher(temporaryDirectory);

        var published = publisher.publish(generated("scenario.robot"));

        assertThat(published.fileName()).isEqualTo("scenario.robot");
        assertThat(published.path().getParent()).isEqualTo(temporaryDirectory.toRealPath());
        assertThat(Files.readString(published.path())).isEqualTo(SOURCE);
        assertThat(temporaryFiles()).isEmpty();
    }

    @Test
    void publishesSuiteReadableByTheUnprivilegedRobotUser() throws Exception {
        assumeTrue(supportsPosixPermissions(temporaryDirectory), "Permissions POSIX non disponibles");

        var published = publisher(temporaryDirectory).publish(generated("scenario.robot"));

        assertThat(Files.getPosixFilePermissions(published.path()))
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
        assertThat(Files.readString(published.path())).isEqualTo(generated.robotSource());
    }

    @Test
    void rejectsInvalidTraversalAndAbsoluteNames() {
        RobotSuitePublisher publisher = publisher(temporaryDirectory);

        for (String name : new String[]{"../scenario.robot", "sub/scenario.robot", "C:\\scenario.robot",
                temporaryDirectory.resolve("scenario.robot").toString(), "scenario.txt", "Scenario.robot"}) {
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
        assertThat(Files.readString(published.path())).isEqualTo(SOURCE);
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
}
