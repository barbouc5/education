package com.scholarmba.robotrunner.model;

import java.util.List;

/** Immutable, bounded payload sent to the execution container over stdin. */
public record VerifiedExecutionBundle(int schemaVersion, FileEntry suite, List<FileEntry> resources, long expiresAtEpochMilli) {
    public VerifiedExecutionBundle {
        resources = List.copyOf(resources);
    }

    public VerifiedExecutionBundle(int version, FileEntry suite, List<FileEntry> resources) {
        this(version, suite, resources, java.time.Instant.now().plusSeconds(30).toEpochMilli());
    }

    public record FileEntry(String path, String sha256, long byteSize, String base64Content) { }
}
