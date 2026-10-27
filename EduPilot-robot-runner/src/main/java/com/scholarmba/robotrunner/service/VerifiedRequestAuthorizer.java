package com.scholarmba.robotrunner.service;

import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.model.VerifiedExecutionRequest;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** Verifies short-lived HMAC authorization and consumes it durably before snapshot I/O. */
@Component
public class VerifiedRequestAuthorizer {
    private static final Duration MAX_CLOCK_SKEW = Duration.ofSeconds(5);
    private final RobotRunnerProperties properties;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public VerifiedRequestAuthorizer(RobotRunnerProperties properties) {
        this(properties, Clock.systemUTC());
    }

    VerifiedRequestAuthorizer(RobotRunnerProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public void authorizeAndConsume(VerifiedExecutionRequest request) {
        String secret = properties.getAuthToken();
        if (secret == null || secret.isBlank() || request.schemaVersion() != 1
                || !VerifiedRequestSignature.valid(request, secret)) {
            throw new VerifiedAuthorizationException("Invalid verified execution signature", false);
        }
        Instant now = clock.instant();
        Duration requestedTtl;
        try {
            requestedTtl = Duration.between(request.issuedAt(), request.expiresAt());
        } catch (RuntimeException exception) {
            throw new VerifiedAuthorizationException("Invalid verified authorization lifetime", false);
        }
        if (request.issuedAt().isAfter(now.plus(MAX_CLOCK_SKEW))
                || !request.expiresAt().isAfter(now)
                || requestedTtl.isNegative() || requestedTtl.isZero()
                || requestedTtl.compareTo(properties.getVerifiedAuthorizationTtl()) > 0) {
            throw new VerifiedAuthorizationException("Expired verified execution authorization", false);
        }
        consume(request.authorizationId().toString(), request.expiresAt());
    }

    public void requireStillValid(VerifiedExecutionRequest request) {
        if (!request.expiresAt().isAfter(clock.instant())) {
            throw new VerifiedAuthorizationException("Verified execution authorization expired before launch", false);
        }
    }

    private void consume(String identifier, Instant expiresAt) {
        try {
            Path root = markerRoot();
            Path marker = root.resolve(identifier).normalize();
            if (!marker.getParent().equals(root)) throw new IOException("Invalid replay marker");
            try (var channel = java.nio.channels.FileChannel.open(marker, StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                var content = java.nio.ByteBuffer.wrap(expiresAt.toString().getBytes(StandardCharsets.US_ASCII));
                while (content.hasRemaining()) channel.write(content);
                channel.force(true);
            }
            if (Files.getFileStore(marker).supportsFileAttributeView(PosixFileAttributeView.class)) {
                Files.setPosixFilePermissions(marker, PosixFilePermissions.fromString("rw-------"));
            }
            try (var directory = java.nio.channels.FileChannel.open(root, StandardOpenOption.READ)) {
                directory.force(true);
            }
        } catch (FileAlreadyExistsException exception) {
            throw new VerifiedAuthorizationException("Verified authorization already consumed", true);
        } catch (IOException | SecurityException exception) {
            throw new VerifiedAuthorizationException("Replay protection storage unavailable", false);
        }
    }

    private Path markerRoot() throws IOException {
        Path results = properties.getResultsDirectory().toAbsolutePath().normalize();
        Files.createDirectories(results);
        if (Files.isSymbolicLink(results) || !Files.isDirectory(results, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Unsafe results directory");
        }
        Path root = results.resolve(".verified-authorizations");
        Files.createDirectories(root);
        if (Files.isSymbolicLink(root) || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Unsafe replay marker directory");
        }
        if (Files.getFileStore(root).supportsFileAttributeView(PosixFileAttributeView.class)) {
            Files.setPosixFilePermissions(root, PosixFilePermissions.fromString("rwx------"));
        }
        return root;
    }
}
