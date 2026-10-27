package com.scholarmba.robotrunner.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.model.ExecutionResponse;
import com.scholarmba.robotrunner.model.ReportType;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Set;

/** Signed terminal evidence; report presence alone never establishes an outcome. */
@Component
public class ReportIntegrityService {
    private static final String MANIFEST = ".edupilot-result-integrity.json";
    private final RobotRunnerProperties properties;
    private final ObjectMapper json;

    public ReportIntegrityService(RobotRunnerProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
    }

    public void seal(ExecutionResponse execution) {
        if (execution == null || execution.status() == null || execution.startedAt() == null || execution.finishedAt() == null
                || !Set.of("PASSED", "FAILED", "ERROR", "TIMED_OUT").contains(execution.status().name())
                || ("PASSED".equals(execution.status().name()) && !Integer.valueOf(0).equals(execution.exitCode()))) return;
        Path directory = executionDirectory(execution.id());
        try {
            Files.createDirectories(directory);
            Map<String, ReportEvidence> reports = new LinkedHashMap<>();
            for (ReportType type : ReportType.values()) {
                Path path = directory.resolve(type.fileName());
                if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) continue;
                byte[] content = readVerifiedFile(path);
                reports.put(type.fileName(), new ReportEvidence(sha256(content), content.length));
            }
            UnsignedManifest unsigned = new UnsignedManifest(1, execution.id(), execution.suite(), execution.status().name(),
                    execution.queuedAt(), execution.startedAt(), execution.finishedAt(), execution.exitCode(), reports);
            SignedManifest signed = new SignedManifest(unsigned.schemaVersion(), unsigned.executionId(), unsigned.suite(),
                    unsigned.status(), unsigned.queuedAt(), unsigned.startedAt(), unsigned.finishedAt(), unsigned.exitCode(),
                    unsigned.reports(), sign(unsigned));
            writeAtomically(directory, json.writeValueAsBytes(signed));
        } catch (Exception exception) {
            // Execution status remains reliable, but reports deliberately remain unavailable without a durable proof.
        }
    }

    public Resource verifiedReport(UUID executionId, ReportType type) {
        Path directory = executionDirectory(executionId);
        try {
            SignedManifest signed = verifiedManifest(executionId);
            ReportEvidence evidence = signed.reports() == null ? null : signed.reports().get(type.fileName());
            if (evidence == null || evidence.byteSize() < 0 || evidence.byteSize() > properties.getVerifiedMaxReportBytes()) {
                throw new ExecutionNotFoundException();
            }
            Path reportPath = directory.resolve(type.fileName()).normalize();
            if (!reportPath.getParent().equals(directory)) throw new ExecutionNotFoundException();
            byte[] content = readVerifiedFile(reportPath);
            if (content.length != evidence.byteSize() || !constantEquals(sha256(content), evidence.sha256())) {
                throw new ExecutionNotFoundException();
            }
            return new ByteArrayResource(content) {
                @Override public String getFilename() { return type.fileName(); }
            };
        } catch (ExecutionNotFoundException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ExecutionNotFoundException();
        }
    }

    /** Only signed terminal process evidence can recover status after restart; never file presence. */
    public ExecutionResponse recoveredExecution(UUID id) {
        SignedManifest signed = verifiedManifest(id);
        return new ExecutionResponse(id, signed.suite(),
                com.scholarmba.robotrunner.model.ExecutionStatus.valueOf(signed.status()), signed.queuedAt(),
                signed.startedAt(), signed.finishedAt(), signed.exitCode(), "Résultat terminal vérifié après redémarrage");
    }

    private SignedManifest verifiedManifest(UUID executionId) {
        try {
            Path path = executionDirectory(executionId).resolve(MANIFEST);
            if (Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                throw new ExecutionNotFoundException();
            SignedManifest signed = json.readValue(readBounded(path, 262_144L), SignedManifest.class);
            UnsignedManifest unsigned = new UnsignedManifest(signed.schemaVersion(), signed.executionId(), signed.suite(),
                    signed.status(), signed.queuedAt(), signed.startedAt(), signed.finishedAt(), signed.exitCode(), signed.reports());
            if (signed.schemaVersion() != 1 || !executionId.equals(signed.executionId()) || signed.queuedAt() == null
                    || signed.finishedAt() == null || signed.startedAt() == null
                    || signed.startedAt().isBefore(signed.queuedAt()) || signed.finishedAt().isBefore(signed.startedAt())
                    || !Set.of("PASSED", "FAILED", "ERROR", "TIMED_OUT").contains(signed.status())
                    || ("PASSED".equals(signed.status()) && !Integer.valueOf(0).equals(signed.exitCode()))
                    || signed.signature() == null || !constantEquals(sign(unsigned), signed.signature()))
                throw new ExecutionNotFoundException();
            return signed;
        } catch (Exception exception) {
            throw new ExecutionNotFoundException();
        }
    }

    private byte[] readVerifiedFile(Path path) throws IOException {
        if (Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Unsafe report");
        }
        return readBounded(path, properties.getVerifiedMaxReportBytes());
    }

    private byte[] readBounded(Path path, long maximum) throws IOException {
        long size = Files.size(path);
        if (size < 0 || size > maximum) throw new IOException("Report too large");
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
             ByteArrayOutputStream output = new ByteArrayOutputStream((int) Math.min(size, 1_048_576L))) {
            ByteBuffer buffer = ByteBuffer.allocate(8192);
            while (true) {
                int count = channel.read(buffer);
                if (count < 0) break;
                if ((long) output.size() + count > maximum) throw new IOException("Report too large");
                output.write(buffer.array(), 0, count);
                buffer.clear();
            }
            if (output.size() != size) throw new IOException("Report changed while reading");
            return output.toByteArray();
        }
    }

    private void writeAtomically(Path directory, byte[] content) throws IOException {
        Path temporary = Files.createTempFile(directory, ".result-integrity-", ".tmp");
        try {
            Files.write(temporary, content, StandardOpenOption.TRUNCATE_EXISTING);
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(temporary, directory.resolve(MANIFEST), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            throw new IOException("Atomic report evidence unavailable", exception);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private Path executionDirectory(UUID id) {
        Path root = properties.getResultsDirectory().toAbsolutePath().normalize();
        Path directory = root.resolve(id.toString()).normalize();
        if (!directory.getParent().equals(root)) throw new ExecutionNotFoundException();
        if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)
                && (Files.isSymbolicLink(root) || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS))) {
            throw new ExecutionNotFoundException();
        }
        if (Files.exists(directory, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(directory)) {
            throw new ExecutionNotFoundException();
        }
        return directory;
    }

    private String sign(UnsignedManifest manifest) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(properties.getAuthToken().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(canonical(manifest).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", exception);
        }
    }

    private static String canonical(UnsignedManifest manifest) {
        StringBuilder result = new StringBuilder();
        List<String> values = List.of(Integer.toString(manifest.schemaVersion()), text(manifest.executionId()),
                text(manifest.suite()), text(manifest.status()), text(manifest.queuedAt()), text(manifest.startedAt()),
                text(manifest.finishedAt()), text(manifest.exitCode()));
        values.forEach(value -> field(result, value));
        if (manifest.reports() != null) manifest.reports().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> { field(result, entry.getKey()); field(result, entry.getValue().sha256());
                    field(result, Long.toString(entry.getValue().byteSize())); });
        return result.toString();
    }

    private static void field(StringBuilder target, String value) {
        String safe = value == null ? "" : value;
        target.append(safe.getBytes(StandardCharsets.UTF_8).length).append(':').append(safe);
    }
    private static String text(Object value) { return value == null ? "" : value.toString(); }
    private static String sha256(byte[] value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); }
        catch (Exception exception) { throw new IllegalStateException(exception); }
    }
    private static boolean constantEquals(String left, String right) {
        return left != null && right != null && MessageDigest.isEqual(left.getBytes(StandardCharsets.US_ASCII), right.getBytes(StandardCharsets.US_ASCII));
    }

    public record ReportEvidence(String sha256, long byteSize) { }
    public record UnsignedManifest(int schemaVersion, UUID executionId, String suite, String status,
            java.time.Instant queuedAt, java.time.Instant startedAt, java.time.Instant finishedAt,
            Integer exitCode, Map<String, ReportEvidence> reports) { }
    public record SignedManifest(int schemaVersion, UUID executionId, String suite, String status,
            java.time.Instant queuedAt, java.time.Instant startedAt, java.time.Instant finishedAt,
            Integer exitCode, Map<String, ReportEvidence> reports, String signature) { }
}
