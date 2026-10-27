package com.scholarmba.robotrunner.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Confirms that the certified immutable execution image is present in the Docker daemon. */
@Component
public class DockerExecutionImageVerifier {
    private static final Pattern SHA256 = Pattern.compile("sha256:[0-9a-f]{64}");
    private static final Duration INSPECT_TIMEOUT = Duration.ofSeconds(5);

    @FunctionalInterface
    interface ImageInspector {
        String repoDigests(String immutableReference) throws Exception;
    }

    private final ObjectMapper json;
    private final ImageInspector inspector;

    @Autowired
    public DockerExecutionImageVerifier(ObjectMapper json) {
        this(json, DockerExecutionImageVerifier::inspectWithDocker);
    }

    DockerExecutionImageVerifier(ObjectMapper json, ImageInspector inspector) {
        this.json = json;
        this.inspector = inspector;
    }

    public void requireExecutableCertifiedImage(String imageReference, String certifiedDigest) {
        if (certifiedDigest == null || !SHA256.matcher(certifiedDigest).matches()) {
            throw rejected("CONFIGURED_IMAGE_DIGEST_INVALID");
        }
        if (imageReference == null || !imageReference.endsWith("@" + certifiedDigest)) {
            throw rejected("IMAGE_REFERENCE_NOT_PINNED");
        }

        final String inspected;
        try {
            inspected = inspector.repoDigests(imageReference);
        } catch (Exception exception) {
            throw new VerifiedBundleException("image_resolution", "IMMUTABLE_IMAGE_NOT_EXECUTABLE",
                    "Certified immutable execution image is not available in Docker", exception);
        }

        try {
            JsonNode repoDigests = json.readTree(inspected);
            if (repoDigests == null || !repoDigests.isArray()) throw rejected("IMAGE_INSPECTION_INVALID");
            boolean exactReferenceAvailable = false;
            for (JsonNode value : repoDigests) {
                if (value.isTextual() && imageReference.equals(value.textValue())) {
                    exactReferenceAvailable = true;
                    break;
                }
            }
            if (!exactReferenceAvailable) throw rejected("IMAGE_REFERENCE_DIGEST_NOT_RESOLVED");
        } catch (VerifiedBundleException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new VerifiedBundleException("image_resolution", "IMAGE_INSPECTION_INVALID",
                    "Docker returned invalid image inspection metadata", exception);
        }
    }

    private static String inspectWithDocker(String immutableReference) throws IOException, InterruptedException {
        Process process = new ProcessBuilder("docker", "image", "inspect", "--format",
                "{{json .RepoDigests}}", immutableReference).redirectErrorStream(true).start();
        boolean completed = process.waitFor(INSPECT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        if (!completed) {
            process.destroyForcibly();
            throw new IOException("Docker image inspection timed out");
        }
        byte[] output = process.getInputStream().readNBytes(16_384);
        if (process.exitValue() != 0) throw new IOException("Docker image inspection failed");
        return new String(output, StandardCharsets.UTF_8).trim();
    }

    private VerifiedBundleException rejected(String reason) {
        return new VerifiedBundleException("image_resolution", reason,
                "Certified immutable execution image is not available");
    }
}
