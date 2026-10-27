package com.scholarmba.robotrunner.service;

import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecureFilesystemCompatibilityVerifierTest {
    @TempDir Path directory;

    @Test void acceptsSecureMountedSuiteAndResourceRoots() throws Exception {
        Files.createDirectories(directory.resolve("tests"));
        Files.createDirectories(directory.resolve("resources"));

        assertThatCode(() -> verifier(Files::newDirectoryStream).verifyRoots()).doesNotThrowAnyException();
    }

    @Test void rejectsAStorageProviderWithoutSecureDirectoryStreamsBeforeServingRequests() throws Exception {
        Files.createDirectories(directory.resolve("tests"));
        Files.createDirectories(directory.resolve("resources"));
        SecureFilesystemCompatibilityVerifier.DirectoryStreamOpener unsupported = path -> {
            DirectoryStream<Path> delegate = Files.newDirectoryStream(path);
            return new DirectoryStream<>() {
                @Override public Iterator<Path> iterator() { return delegate.iterator(); }
                @Override public void close() throws IOException { delegate.close(); }
            };
        };

        assertThatThrownBy(() -> verifier(unsupported).verifyRoots())
                .isInstanceOf(SecureFilesystemCompatibilityVerifier.SecureFilesystemStartupException.class)
                .hasMessageContaining("mounted suite root");
    }

    @Test void distinguishesPermissionDeniedAndMissingMountRoots() throws Exception {
        Files.createDirectories(directory.resolve("tests"));
        Files.createDirectories(directory.resolve("resources"));
        SecureFilesystemCompatibilityVerifier.DirectoryStreamOpener denied = path -> {
            throw new AccessDeniedException(path.toString());
        };

        assertThatThrownBy(() -> verifier(denied).verifyRoots())
                .isInstanceOf(SecureFilesystemCompatibilityVerifier.SecureFilesystemStartupException.class)
                .hasMessageContaining("mounted suite root");

        RobotRunnerProperties missing = properties(directory.resolve("missing"));
        assertThatThrownBy(() -> new SecureFilesystemCompatibilityVerifier(missing, Files::newDirectoryStream).verifyRoots())
                .isInstanceOf(SecureFilesystemCompatibilityVerifier.SecureFilesystemStartupException.class)
                .hasMessageContaining("mounted suite root");
    }

    private SecureFilesystemCompatibilityVerifier verifier(SecureFilesystemCompatibilityVerifier.DirectoryStreamOpener opener) {
        return new SecureFilesystemCompatibilityVerifier(properties(directory), opener);
    }

    private RobotRunnerProperties properties(Path root) {
        RobotRunnerProperties properties = new RobotRunnerProperties();
        properties.setE2eDirectory(root);
        return properties;
    }
}
