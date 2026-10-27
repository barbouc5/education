package com.scholarmba.ai.robot.service;

import com.scholarmba.ai.robot.exception.RobotSuitePublicationException;
import com.scholarmba.ai.robot.execution.config.RobotRunnerProperties;
import com.scholarmba.ai.robot.model.GeneratedRobotScenario;
import com.scholarmba.ai.robot.model.PublishedRobotSuite;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Local-filesystem implementation of the technology-neutral Robot suite storage port. */
@Service
public class RobotSuitePublisher implements RobotSuiteStorage {

    private static final Pattern SAFE_FILE_NAME = Pattern.compile(
            "(?<base>[a-z0-9](?:[a-z0-9-]{0,78}[a-z0-9])?)\\.robot"
    );
    private static final int MAX_COLLISION_ATTEMPTS = 10_000;
    private static final Set<PosixFilePermission> SUITE_PERMISSIONS =
            PosixFilePermissions.fromString("rw-r--r--");
    private static final Set<PosixFilePermission> DIRECTORY_PERMISSIONS =
            PosixFilePermissions.fromString("rwxr-xr-x");

    private final RobotRunnerProperties properties;
    // Serializes separate Spring contexts in one JVM before taking the cross-process lock.
    private static final java.util.concurrent.locks.ReentrantLock STORAGE_LOCK = new java.util.concurrent.locks.ReentrantLock();

    public RobotSuitePublisher(RobotRunnerProperties properties) {
        this.properties = properties;
    }

    @Override
    public PublishedRobotSuite publish(GeneratedRobotScenario generated) {
        return publishLocked(generated, false);
    }

    /** Stable publication: an existing target must contain exactly the expected UTF-8 bytes. */
    @Override
    public PublishedRobotSuite publishStable(GeneratedRobotScenario generated) {
        return publishLocked(generated, true);
    }

    private PublishedRobotSuite publishLocked(GeneratedRobotScenario generated, boolean stable) {
        String requestedFileName = validateFileName(generated.fileName());
        Path root = resolvePublicationRoot();
        STORAGE_LOCK.lock();
        try (var channel = FileChannel.open(root.resolve(".edupilot-publication.lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
             var lock = channel.lock()) {
            return writeSuite(generated, stable, requestedFileName, root);
        } catch (IOException | SecurityException exception) {
            throw new RobotSuitePublicationException("Verrou de publication indisponible", exception);
        } finally {
            STORAGE_LOCK.unlock();
        }
    }

    private PublishedRobotSuite writeSuite(GeneratedRobotScenario generated, boolean stable, String requestedFileName, Path root) {
        Path temporaryFile = null;
        Path publishedTarget = null;
        boolean publicationVerified = false;

        try {
            String publishedFileName = stable ? requestedFileName : availableFileName(root, requestedFileName);
            Path target = resolveTarget(root, publishedFileName);
            if (stable && Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                try { verifyPublishedContent(target, generated.robotSource()); }
                catch (IOException e) { throw new com.scholarmba.ai.robot.exception.RobotSuiteContentConflictException(); }
                return receipt(publishedFileName, generated.robotSource());
            }
            temporaryFile = Files.createTempFile(root, ".edupilot-robot-", ".tmp");
            ensureRegularFileInsideRoot(root, temporaryFile);
            Files.writeString(
                    temporaryFile,
                    generated.robotSource(),
                    StandardCharsets.UTF_8,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE
            );
            ensureSuitePermissions(temporaryFile);
            try (var content = FileChannel.open(temporaryFile, StandardOpenOption.WRITE)) { content.force(true); }
            moveAtomically(temporaryFile, target);
            temporaryFile = null;
            publishedTarget = target;
            verifyPublishedContent(target, generated.robotSource());
            publicationVerified = true;
            return receipt(publishedFileName, generated.robotSource());
        } catch (AtomicMoveNotSupportedException exception) {
            throw new RobotSuitePublicationException(
                    "Le systeme de fichiers ne permet pas une publication atomique",
                    exception
            );
        } catch (IOException | SecurityException exception) {
            throw new RobotSuitePublicationException("Publication du fichier Robot impossible", exception);
        } finally {
            deleteTemporaryFile(temporaryFile);
            if (!publicationVerified) {
                deletePublishedTarget(publishedTarget);
            }
        }
    }

    /** Read-only integrity check used by versioned execution before passing a suite to the Runner. */
    @Override
    public boolean matchesPublishedContent(String fileName, String expectedContent) {
        try {
            Path root = resolvePublicationRoot();
            Path target = resolveTarget(root, validateFileName(fileName));
            return !Files.isSymbolicLink(target)
                    && Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
                    && java.util.Arrays.equals(Files.readAllBytes(target), expectedContent.getBytes(StandardCharsets.UTF_8));
        } catch (IOException | SecurityException | RobotSuitePublicationException exception) {
            return false;
        }
    }

    private PublishedRobotSuite receipt(String artifactReference, String content) {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        try {
            String sha256 = java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            );
            return new PublishedRobotSuite(artifactReference, sha256, bytes.length);
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 indisponible", exception);
        }
    }

    void moveAtomically(Path source, Path target) throws IOException {
        Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
    }

    private String validateFileName(String fileName) {
        if (fileName == null || fileName.contains("/") || fileName.contains("\\")
                || fileName.contains("..")) {
            throw new RobotSuitePublicationException("Nom de fichier Robot invalide");
        }
        try {
            if (Path.of(fileName).isAbsolute()) {
                throw new RobotSuitePublicationException("Nom de fichier Robot invalide");
            }
        } catch (java.nio.file.InvalidPathException exception) {
            throw new RobotSuitePublicationException("Nom de fichier Robot invalide", exception);
        }
        Matcher matcher = SAFE_FILE_NAME.matcher(fileName);
        if (!matcher.matches()) {
            throw new RobotSuitePublicationException("Nom de fichier Robot invalide");
        }
        return fileName;
    }

    private Path resolvePublicationRoot() {
        Path configured = properties.getTestsDirectory();
        if (configured == null) {
            throw new RobotSuitePublicationException("Repertoire de publication non configure");
        }
        Path normalized = configured.toAbsolutePath().normalize();
        try {
            if (Files.isSymbolicLink(normalized) || !Files.isDirectory(normalized, LinkOption.NOFOLLOW_LINKS)) {
                throw new RobotSuitePublicationException("Repertoire de publication inaccessible ou non sur");
            }
            Path realRoot = normalized.toRealPath(LinkOption.NOFOLLOW_LINKS);
            ensureDirectoryPermissions(realRoot);
            return realRoot;
        } catch (IOException | SecurityException exception) {
            throw new RobotSuitePublicationException("Repertoire de publication inaccessible", exception);
        }
    }

    private String availableFileName(Path root, String requestedFileName) throws IOException {
        String base = requestedFileName.substring(0, requestedFileName.length() - ".robot".length());
        for (int attempt = 1; attempt <= MAX_COLLISION_ATTEMPTS; attempt++) {
            String suffix = attempt == 1 ? "" : "-" + attempt;
            int maximumBaseLength = 80 - suffix.length();
            String shortenedBase = base.substring(0, Math.min(base.length(), maximumBaseLength));
            String candidate = shortenedBase + suffix + ".robot";
            Path target = resolveTarget(root, candidate);
            if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                return candidate;
            }
        }
        throw new IOException("Aucun nom de fichier Robot disponible");
    }

    private Path resolveTarget(Path root, String fileName) {
        Path target = root.resolve(fileName).normalize();
        if (!target.getParent().equals(root) || !target.startsWith(root)) {
            throw new RobotSuitePublicationException("Chemin de publication Robot invalide");
        }
        return target;
    }

    private void ensureRegularFileInsideRoot(Path root, Path temporaryFile) throws IOException {
        if (!temporaryFile.getParent().toRealPath(LinkOption.NOFOLLOW_LINKS).equals(root)
                || Files.isSymbolicLink(temporaryFile)
                || !Files.isRegularFile(temporaryFile, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Fichier temporaire de publication non sur");
        }
    }

    private void verifyPublishedContent(Path target, String expectedContent) throws IOException {
        if (Files.isSymbolicLink(target)
                || !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
                || !java.util.Arrays.equals(Files.readAllBytes(target), expectedContent.getBytes(StandardCharsets.UTF_8))) {
            throw new IOException("Le fichier publie ne correspond pas au scenario genere");
        }
        if (supportsPosixPermissions(target)
                && !Files.getPosixFilePermissions(target, LinkOption.NOFOLLOW_LINKS)
                .equals(SUITE_PERMISSIONS)) {
            throw new IOException("Les permissions du fichier Robot publie sont invalides");
        }
    }

    private void ensureSuitePermissions(Path path) throws IOException {
        if (supportsPosixPermissions(path)) {
            Files.setPosixFilePermissions(path, SUITE_PERMISSIONS);
        } else if (!path.toFile().setReadable(true, false) && !Files.isReadable(path)) {
            throw new IOException("Le fichier Robot ne peut pas etre rendu lisible");
        }
    }

    private void ensureDirectoryPermissions(Path directory) throws IOException {
        if (supportsPosixPermissions(directory)) {
            Files.setPosixFilePermissions(directory, DIRECTORY_PERMISSIONS);
        } else if ((!directory.toFile().setReadable(true, false) && !Files.isReadable(directory))
                || (!directory.toFile().setExecutable(true, false) && !Files.isExecutable(directory))) {
            throw new IOException("Le repertoire Robot ne peut pas etre rendu traversable");
        }
    }

    private boolean supportsPosixPermissions(Path path) throws IOException {
        return Files.getFileStore(path).supportsFileAttributeView(PosixFileAttributeView.class);
    }

    private void deleteTemporaryFile(Path temporaryFile) {
        if (temporaryFile != null) {
            try {
                Files.deleteIfExists(temporaryFile);
            } catch (IOException | SecurityException ignored) {
                // L'erreur principale de publication reste prioritaire.
            }
        }
    }

    private void deletePublishedTarget(Path publishedTarget) {
        if (publishedTarget != null) {
            try {
                Files.deleteIfExists(publishedTarget);
            } catch (IOException | SecurityException ignored) {
                // L'erreur principale de publication reste prioritaire.
            }
        }
    }
}
