package com.scholarmba.robotrunner.model;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ResourceCertificationAttestation(
        UUID projectId, long configurationVersion, String manifestHash, String runnerId,
        String verifierVersion, String imageDigest, Instant verifiedAt, Instant expiresAt, String nonce,
        List<ResourceVerificationReport.VerifiedResource> resources,
        List<ResourceVerificationReport.VerifiedKeyword> keywords,
        String keyId, String signature
) { }
