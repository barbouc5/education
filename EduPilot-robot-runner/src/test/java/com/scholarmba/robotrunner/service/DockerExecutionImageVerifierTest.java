package com.scholarmba.robotrunner.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DockerExecutionImageVerifierTest {
    private static final String CURRENT_REPO_DIGEST =
            "sha256:1e8bd923f73c202495f7710c1af52c90f8cb4b127189c817d01b9d6b3db7c83f";
    private static final String STALE_CONFIGURED_DIGEST =
            "sha256:eb8a4716904c8cc0cdcde1fbeb8f44f83b760465b1d02f9fc253898829d464e0";

    @Test
    void rejectsCurrentTagOnlyComposeConfigurationEvenWhenPayloadDigestMatchesConfiguredDigest() {
        AtomicBoolean inspected = new AtomicBoolean();
        DockerExecutionImageVerifier verifier = new DockerExecutionImageVerifier(new ObjectMapper(), reference -> {
            inspected.set(true);
            return "[]";
        });

        assertThatThrownBy(() -> verifier.requireExecutableCertifiedImage(
                "edupilot-robot-framework:18.9.1", STALE_CONFIGURED_DIGEST))
                .isInstanceOfSatisfying(VerifiedBundleException.class, exception -> {
                    assertThat(exception.stage()).isEqualTo("image_resolution");
                    assertThat(exception.reasonCode()).isEqualTo("IMAGE_REFERENCE_NOT_PINNED");
                });
        assertThat(inspected).isFalse();
    }

    @Test
    void acceptsOnlyDigestReferenceActuallyReportedByDocker() {
        String reference = "edupilot-robot-framework@" + CURRENT_REPO_DIGEST;
        DockerExecutionImageVerifier verifier = new DockerExecutionImageVerifier(new ObjectMapper(), requested ->
                "[\"" + reference + "\"]");

        verifier.requireExecutableCertifiedImage(reference, CURRENT_REPO_DIGEST);
    }

    @Test
    void rejectsPinnedReferenceWhenDockerDoesNotResolveThatRepoDigest() {
        String reference = "edupilot-robot-framework@" + CURRENT_REPO_DIGEST;
        DockerExecutionImageVerifier verifier = new DockerExecutionImageVerifier(new ObjectMapper(), requested ->
                "[\"edupilot-robot-framework@" + STALE_CONFIGURED_DIGEST + "\"]");

        assertThatThrownBy(() -> verifier.requireExecutableCertifiedImage(reference, CURRENT_REPO_DIGEST))
                .isInstanceOfSatisfying(VerifiedBundleException.class, exception ->
                        assertThat(exception.reasonCode()).isEqualTo("IMAGE_REFERENCE_DIGEST_NOT_RESOLVED"));
    }

    @Test
    void rejectsTagAndDigestDisagreementBeforeInspectingDocker() {
        AtomicBoolean inspected = new AtomicBoolean();
        DockerExecutionImageVerifier verifier = new DockerExecutionImageVerifier(new ObjectMapper(), reference -> {
            inspected.set(true);
            return "[]";
        });
        String reference = "edupilot-robot-framework@" + STALE_CONFIGURED_DIGEST;

        assertThatThrownBy(() -> verifier.requireExecutableCertifiedImage(reference, CURRENT_REPO_DIGEST))
                .isInstanceOfSatisfying(VerifiedBundleException.class, exception ->
                        assertThat(exception.reasonCode()).isEqualTo("IMAGE_REFERENCE_NOT_PINNED"));
        assertThat(inspected).isFalse();
    }
}
