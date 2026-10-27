package com.scholarmba.robotrunner.service;

import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.model.ResourceCertificationAttestation;
import com.scholarmba.robotrunner.model.ResourceCertificationRequest;
import com.scholarmba.robotrunner.model.ResourceCertificationResponse;
import com.scholarmba.robotrunner.model.ResourceVerificationReport;
import org.springframework.stereotype.Service;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;

@Service
public class ResourceCertificationService {
    private final ResourceVerificationService verification;
    private final RobotRunnerProperties properties;
    private final ObjectMapper canonical;
    public ResourceCertificationService(ResourceVerificationService verification, RobotRunnerProperties properties, ObjectMapper mapper) {
        this.verification = verification; this.properties = properties;
        this.canonical = mapper.copy().findAndRegisterModules()
                .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
                .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);
    }
    public ResourceCertificationResponse certify(ResourceCertificationRequest request) {
        ResourceVerificationReport report = verification.verify(request.manifest());
        if (!report.valid()) return new ResourceCertificationResponse(report, null);
        if ("unconfigured".equals(properties.getImageDigest()))
            throw new ResourceVerificationUnavailableException("attestation", "image_digest_unconfigured",
                    "Certified Robot image digest is not configured");
        Instant verifiedAt = Instant.now();
        ResourceCertificationAttestation unsigned = new ResourceCertificationAttestation(request.projectId(), request.configurationVersion(),
                sha256(bytes(request.manifest())), properties.getRunnerId(), properties.getVerifierVersion(),
                properties.getImageDigest(), verifiedAt, verifiedAt.plus(properties.getCertificationTtl()), request.nonce(),
                report.resources(), report.keywords(), properties.getSigningKeyId(), null);
        return new ResourceCertificationResponse(report, new ResourceCertificationAttestation(unsigned.projectId(), unsigned.configurationVersion(),
                unsigned.manifestHash(), unsigned.runnerId(), unsigned.verifierVersion(), unsigned.imageDigest(), unsigned.verifiedAt(),
                unsigned.expiresAt(), unsigned.nonce(), unsigned.resources(), unsigned.keywords(), unsigned.keyId(), sign(bytes(unsigned))));
    }
    private String sign(byte[] payload) {
        try {
            byte[] encoded = signingPrivateKey();
            if (encoded == null)
                throw new ResourceVerificationUnavailableException("attestation_signing", "signing_key_missing",
                        "Runner signing key is not configured");
            PrivateKey key = KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(
                    encoded));
            Signature signature = Signature.getInstance("Ed25519"); signature.initSign(key); signature.update(payload);
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (ResourceVerificationUnavailableException exception) { throw exception;
        } catch (Exception exception) {
            throw new ResourceVerificationUnavailableException("attestation_signing", "signing_key_invalid",
                    "Runner signing key cannot be loaded or used", exception, null);
        }
    }
    private byte[] signingPrivateKey() throws Exception {
        if (properties.getSigningPrivateKeyFile() != null) return Files.readAllBytes(properties.getSigningPrivateKeyFile());
        if (properties.getSigningPrivateKey() == null || properties.getSigningPrivateKey().isBlank()) return null;
        return Base64.getDecoder().decode(properties.getSigningPrivateKey());
    }
    private byte[] bytes(Object value) { try { return canonical.writeValueAsBytes(value); }
        catch (Exception exception) { throw new ResourceVerificationUnavailableException("attestation_serialization",
                "attestation_serialization_failed", "Runner attestation cannot be serialized", exception, null); } }
    private String sha256(byte[] data) { try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data)); }
        catch (Exception exception) { throw new IllegalStateException(exception); } }
}
