package com.scholarmba.robotrunner.service;

import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.attribute.BasicFileAttributes;

/** Fails startup when mounted suite/resource roots cannot support secure descriptor-relative capture. */
@Component
public class SecureFilesystemCompatibilityVerifier implements ApplicationRunner {
    private static final Logger LOGGER = LoggerFactory.getLogger(SecureFilesystemCompatibilityVerifier.class);

    private final RobotRunnerProperties properties;
    private final DirectoryStreamOpener opener;

    @Autowired
    public SecureFilesystemCompatibilityVerifier(RobotRunnerProperties properties) {
        this(properties, Files::newDirectoryStream);
    }

    SecureFilesystemCompatibilityVerifier(RobotRunnerProperties properties, DirectoryStreamOpener opener) {
        this.properties = properties;
        this.opener = opener;
    }

    @Override
    public void run(ApplicationArguments args) {
        verifyRoots();
    }

    void verifyRoots() {
        Path e2e = properties.getE2eDirectory().toAbsolutePath().normalize();
        verifyRoot("suite", e2e.resolve("tests"));
        verifyRoot("resource", e2e.resolve("resources"));
    }

    private void verifyRoot(String role, Path configuredRoot) {
        Path root = configuredRoot.toAbsolutePath().normalize();
        BasicFileAttributes rootAttributes;
        try {
            rootAttributes = Files.readAttributes(root, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException exception) {
            reject(role, "root_missing", exception.getClass().getSimpleName());
            return;
        } catch (AccessDeniedException exception) {
            reject(role, "root_permission_denied", exception.getClass().getSimpleName());
            return;
        } catch (IOException exception) {
            reject(role, "root_attributes_unavailable", exception.getClass().getSimpleName());
            return;
        }
        if (rootAttributes.isSymbolicLink()) reject(role, "root_symbolic_link_forbidden", null);
        if (!rootAttributes.isDirectory()) reject(role, "root_not_directory", null);
        try (DirectoryStream<Path> stream = opener.open(root)) {
            if (!(stream instanceof SecureDirectoryStream<?>)) {
                reject(role, "secure_directory_stream_unsupported", UnsupportedOperationException.class.getSimpleName());
            }
            LOGGER.info("verified_filesystem_startup_check rootRole={} provider={} secureDirectoryStream=true",
                    role, root.getFileSystem().provider().getClass().getSimpleName());
        } catch (SecureFilesystemStartupException exception) {
            throw exception;
        } catch (AccessDeniedException exception) {
            reject(role, "root_permission_denied", exception.getClass().getSimpleName());
        } catch (NoSuchFileException exception) {
            reject(role, "root_missing", exception.getClass().getSimpleName());
        } catch (NotDirectoryException exception) {
            reject(role, "root_not_directory", exception.getClass().getSimpleName());
        } catch (IOException exception) {
            reject(role, "root_open_failed", exception.getClass().getSimpleName());
        }
    }

    private void reject(String role, String reason, String exceptionType) {
        LOGGER.error("verified_filesystem_startup_check rootRole={} secureDirectoryStream=false reason={} exceptionType={}",
                role, reason, exceptionType == null ? "none" : exceptionType);
        throw new SecureFilesystemStartupException("Runner requires secure filesystem access for mounted " + role + " root");
    }

    @FunctionalInterface
    interface DirectoryStreamOpener {
        DirectoryStream<Path> open(Path path) throws IOException;
    }

    static class SecureFilesystemStartupException extends IllegalStateException {
        SecureFilesystemStartupException(String message) { super(message); }
    }
}
