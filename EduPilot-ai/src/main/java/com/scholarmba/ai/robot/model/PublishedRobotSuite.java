package com.scholarmba.ai.robot.model;

/** Storage-independent receipt for a published Robot artifact. */
public record PublishedRobotSuite(String artifactReference, String sha256, long byteSize) {

    /** Historical accessor kept for callers that still name the opaque reference as a file. */
    public String fileName() {
        return artifactReference;
    }
}
