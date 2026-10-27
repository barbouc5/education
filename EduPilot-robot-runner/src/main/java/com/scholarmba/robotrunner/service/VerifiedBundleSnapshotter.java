package com.scholarmba.robotrunner.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.model.VerifiedExecutionBundle;
import com.scholarmba.robotrunner.model.VerifiedExecutionRequest;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.AccessDeniedException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.BasicFileAttributeView;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Captures all authorized bytes synchronously; queued work never reads mutable suite/resource volumes. */
@Component
public class VerifiedBundleSnapshotter {
    private static final Pattern SUITE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,121}\\.robot");
    private static final Pattern RESOURCE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._/-]{0,238}\\.(?:robot|resource)");
    private final RobotRunnerProperties properties;
    private final ObjectMapper json;
    private final Clock clock;
    private final DirectoryStreamOpener directoryStreamOpener;

    @org.springframework.beans.factory.annotation.Autowired
    public VerifiedBundleSnapshotter(RobotRunnerProperties properties, ObjectMapper json) {
        this(properties, json, Clock.systemUTC());
    }

    VerifiedBundleSnapshotter(RobotRunnerProperties properties, ObjectMapper json, Clock clock) {
        this(properties, json, clock, Files::newDirectoryStream);
    }

    VerifiedBundleSnapshotter(RobotRunnerProperties properties, ObjectMapper json, Clock clock,
                              DirectoryStreamOpener directoryStreamOpener) {
        this.properties = properties;
        this.json = json;
        this.clock = clock;
        this.directoryStreamOpener = directoryStreamOpener;
    }

    public byte[] capture(VerifiedExecutionRequest request) {
        if (request.resources().size() > properties.getVerifiedMaxResources()) {
            throw new VerifiedBundleException("bundle_limits", "RESOURCE_COUNT_LIMIT", "Too many verified resources");
        }
        Instant deadline = clock.instant().plus(properties.getVerifiedPreparationTimeout());
        Path e2e = properties.getE2eDirectory().toAbsolutePath().normalize();
        Path tests = safeRoot(e2e.resolve("tests"), "suite_root");
        Path resources = safeRoot(e2e.resolve("resources"), "resource_root");
        Set<String> unique = new HashSet<>();
        String suitePath = safePath(request.suiteReference(), true);
        unique.add("suite:" + suitePath);
        Captured suite = read("suite_capture", tests, suitePath, request.suiteSha256(), request.suiteBytes(), deadline);
        long total = suite.bytes().length;
        if (total > properties.getVerifiedMaxBundleBytes()) throw new VerifiedBundleException(
                "bundle_limits", "RAW_BUNDLE_SIZE_LIMIT", "Verified bundle too large");

        List<VerifiedExecutionBundle.FileEntry> entries = new ArrayList<>();
        List<VerifiedExecutionRequest.ResourceExpectation> sorted = request.resources().stream()
                .sorted(Comparator.comparing(VerifiedExecutionRequest.ResourceExpectation::relativePath)).toList();
        for (VerifiedExecutionRequest.ResourceExpectation resource : sorted) {
            checkDeadline(deadline);
            String path = safePath(resource.relativePath(), false);
            if (!unique.add("resource:" + path)) throw new VerifiedBundleException(
                    "resource_capture", "DUPLICATE_RESOURCE", "Duplicate verified resource");
            long remaining = properties.getVerifiedMaxBundleBytes() - total;
            Captured captured = read("resource_capture", resources, path, resource.sha256(), null, deadline, remaining);
            total += captured.bytes().length;
            if (total > properties.getVerifiedMaxBundleBytes()) throw new VerifiedBundleException(
                    "bundle_limits", "RAW_BUNDLE_SIZE_LIMIT", "Verified bundle too large");
            entries.add(entry(path, captured));
        }
        checkDeadline(deadline);
        try {
            byte[] serialized = json.writeValueAsBytes(new VerifiedExecutionBundle(1, entry(suitePath, suite), entries,
                    request.expiresAt().toEpochMilli()));
            checkDeadline(deadline);
            long serializedLimit = properties.getVerifiedMaxBundleBytes() * 2L + 65_536L;
            if (serialized.length > serializedLimit) throw new VerifiedBundleException(
                    "bundle_serialization", "SERIALIZED_BUNDLE_SIZE_LIMIT", "Serialized verified bundle too large");
            return serialized;
        } catch (IOException exception) {
            throw new VerifiedBundleException("bundle_serialization", "SERIALIZATION_FAILED",
                    "Cannot serialize verified bundle", exception);
        }
    }

    private Captured read(String stage, Path root, String relative, String expectedHash, Long expectedBytes, Instant deadline) {
        return read(stage, root, relative, expectedHash, expectedBytes, deadline, properties.getVerifiedMaxBundleBytes());
    }

    private Captured read(String stage, Path root, String relative, String expectedHash, Long expectedBytes,
                          Instant deadline, long maximumBytes) {
        checkDeadline(deadline);
        Path target = root.resolve(relative).normalize();
        if (!target.startsWith(root) || target.equals(root)) throw new VerifiedBundleException(
                stage, "PATH_ESCAPES_ROOT", "Verified path escapes root");
        // Start at the actual mounted suite/resource root. Opening '/' first can select a
        // different filesystem provider from the Docker/Kubernetes volume holding this file.
        // All descendants are then opened relative to stable directory descriptors.
        List<DirectoryStream<Path>> opened = new ArrayList<>();
        try {
            DirectoryStream<Path> initial = directoryStreamOpener.open(root);
            opened.add(initial);
            if (!(initial instanceof SecureDirectoryStream<Path> secure)) {
                throw new VerifiedBundleException(stage, "SECURE_FILESYSTEM_UNAVAILABLE",
                        "Mounted verification root does not provide SecureDirectoryStream",
                        new UnsupportedOperationException("SecureDirectoryStream unavailable for mounted root"));
            }
            Path relativePath = Path.of(relative);
            for (int i = 0; i < relativePath.getNameCount() - 1; i++) {
                Path component = relativePath.getName(i);
                BasicFileAttributes directoryAttributes = secure
                        .getFileAttributeView(component, BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS)
                        .readAttributes();
                if (directoryAttributes.isSymbolicLink()) throw new VerifiedBundleException(
                        stage, "SYMBOLIC_LINK_FORBIDDEN", "Verified path contains a symbolic link");
                if (!directoryAttributes.isDirectory()) throw new VerifiedBundleException(
                        stage, "PATH_COMPONENT_NOT_DIRECTORY", "Verified path component is not a directory");
                secure = secure.newDirectoryStream(component, LinkOption.NOFOLLOW_LINKS);
                opened.add(secure);
                checkDeadline(deadline);
            }
            Path name = relativePath.getFileName();
            BasicFileAttributeView attributes = secure.getFileAttributeView(name, BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
            BasicFileAttributes before = attributes.readAttributes();
            if (before.isSymbolicLink()) throw new VerifiedBundleException(
                    stage, "SYMBOLIC_LINK_FORBIDDEN", "Verified file is a symbolic link");
            if (!before.isRegularFile()) throw new VerifiedBundleException(
                    stage, "FILE_NOT_REGULAR", "Verified file is not a regular file");
            if (before.size() < 0 || before.size() > maximumBytes) {
                throw new VerifiedBundleException(stage, "FILE_SIZE_LIMIT", "Verified file too large");
            }
            if (expectedBytes != null && before.size() != expectedBytes) throw new VerifiedBundleException(
                    stage, "FILE_SIZE_MISMATCH", "Verified file size mismatch");
            byte[] bytes;
            try (SeekableByteChannel channel = secure.newByteChannel(name, Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS))) {
                bytes = readBounded(stage, channel, before.size(), deadline, maximumBytes);
            }
            BasicFileAttributes after = attributes.readAttributes();
            if (after.isSymbolicLink()) throw new VerifiedBundleException(
                    stage, "SYMBOLIC_LINK_FORBIDDEN", "Verified file became a symbolic link during capture");
            if (!after.isRegularFile() || before.size() != after.size()
                    || !before.lastModifiedTime().equals(after.lastModifiedTime())
                    || (before.fileKey() != null && !before.fileKey().equals(after.fileKey()))) {
                throw new VerifiedBundleException(stage, "FILE_CHANGED_DURING_CAPTURE", "Verified file changed during capture");
            }
            String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            if (!MessageDigest.isEqual(actual.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                    expectedHash.getBytes(java.nio.charset.StandardCharsets.US_ASCII))) {
                throw new VerifiedBundleException(stage, "FILE_DIGEST_MISMATCH", "Verified file digest mismatch");
            }
            return new Captured(bytes, actual);
        } catch (VerifiedBundleException exception) {
            throw exception;
        } catch (java.nio.file.NoSuchFileException exception) {
            throw new VerifiedBundleException(stage, "FILE_NOT_FOUND", "Verified file not found", exception);
        } catch (AccessDeniedException exception) {
            throw new VerifiedBundleException(stage, "FILE_PERMISSION_DENIED", "Permission denied while capturing verified file", exception);
        } catch (NotDirectoryException exception) {
            throw new VerifiedBundleException(stage, "PATH_COMPONENT_NOT_DIRECTORY", "Verified path component is not a directory", exception);
        } catch (UnsupportedOperationException exception) {
            throw new VerifiedBundleException(stage, "SECURE_FILESYSTEM_OPERATION_UNAVAILABLE",
                    "Mounted filesystem cannot perform secure file capture", exception);
        } catch (Exception exception) {
            throw new VerifiedBundleException(stage, "FILE_CAPTURE_IO_FAILED", "Cannot capture verified file", exception);
        } finally {
            for (int i = opened.size() - 1; i >= 0; i--) {
                try { opened.get(i).close(); } catch (IOException ignored) { }
            }
        }
    }

    private byte[] readBounded(String stage, SeekableByteChannel channel, long expectedSize,
                               Instant deadline, long maximum) throws IOException {
        try (ByteArrayOutputStream output = new ByteArrayOutputStream((int) Math.min(expectedSize, 1_048_576L))) {
            ByteBuffer buffer = ByteBuffer.allocate(8192);
            while (true) {
                checkDeadline(deadline);
                int count = channel.read(buffer);
                if (count < 0) break;
                if ((long) output.size() + count > maximum) throw new VerifiedBundleException(
                        stage, "FILE_SIZE_LIMIT", "Verified file too large");
                output.write(buffer.array(), 0, count);
                buffer.clear();
            }
            if (output.size() != expectedSize) throw new VerifiedBundleException(
                    stage, "FILE_SIZE_CHANGED_DURING_READ", "Verified file changed during capture");
            return output.toByteArray();
        }
    }

    private Path safeRoot(Path value, String stage) {
        try {
            if (Files.isSymbolicLink(value) || !Files.isDirectory(value, LinkOption.NOFOLLOW_LINKS)) {
                throw new VerifiedBundleException(stage, "ROOT_UNAVAILABLE", "Verified root unavailable");
            }
            return value.toRealPath(LinkOption.NOFOLLOW_LINKS);
        } catch (VerifiedBundleException exception) {
            throw exception;
        } catch (IOException | SecurityException exception) {
            throw new VerifiedBundleException(stage, "ROOT_UNAVAILABLE", "Verified root unavailable", exception);
        }
    }

    private String safePath(String value, boolean suite) {
        String stage = suite ? "suite_path" : "resource_path";
        if (value == null || value.contains("\\") || value.startsWith("/")
                || !(suite ? SUITE : RESOURCE).matcher(value).matches()) {
            throw new VerifiedBundleException(stage, "INVALID_RELATIVE_PATH", "Invalid verified path");
        }
        try {
            Path path = Path.of(value);
            if (path.isAbsolute() || path.getNameCount() > properties.getVerifiedMaxPathDepth()
                    || path.normalize().startsWith("..")
                    || !path.normalize().toString().replace('\\', '/').equals(value)) {
                throw new VerifiedBundleException(stage, "INVALID_RELATIVE_PATH", "Invalid verified path");
            }
            return value;
        } catch (java.nio.file.InvalidPathException exception) {
            throw new VerifiedBundleException(stage, "INVALID_RELATIVE_PATH", "Invalid verified path", exception);
        }
    }

    private void checkDeadline(Instant deadline) {
        if (Thread.currentThread().isInterrupted()) {
            Thread.currentThread().interrupt();
            throw new VerifiedBundleException("bundle_capture", "PREPARATION_INTERRUPTED",
                    "Verified bundle preparation interrupted");
        }
        if (!clock.instant().isBefore(deadline)) throw new VerifiedBundleException(
                "bundle_capture", "PREPARATION_TIMEOUT", "Verified bundle preparation timed out");
    }

    private static VerifiedExecutionBundle.FileEntry entry(String path, Captured captured) {
        return new VerifiedExecutionBundle.FileEntry(path, captured.sha256(), captured.bytes().length,
                Base64.getEncoder().encodeToString(captured.bytes()));
    }

    private record Captured(byte[] bytes, String sha256) { }

    @FunctionalInterface
    interface DirectoryStreamOpener {
        DirectoryStream<Path> open(Path path) throws IOException;
    }
}
