package com.scholarmba.robotrunner.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.model.ResourceCertificationRequest;
import com.scholarmba.robotrunner.model.ResourceVerificationReport;
import com.scholarmba.robotrunner.model.ResourceVerificationRequest;
import org.junit.jupiter.api.Test;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class ResourceCertificationServiceTest {
    @Test void signsOnlySuccessfulVerificationWithConfiguredKey() throws Exception {
        ResourceVerificationService verification = mock(ResourceVerificationService.class);
        when(verification.verify(any())).thenReturn(new ResourceVerificationReport(true,
                List.of(new ResourceVerificationReport.VerifiedResource("common.robot", "a".repeat(64))), List.of(), List.of()));
        RobotRunnerProperties properties = properties();
        ResourceCertificationRequest request = request();
        var response = new ResourceCertificationService(verification, properties, new ObjectMapper()).certify(request);
        assertThat(response.attestation()).isNotNull();
        assertThat(response.attestation().manifestHash()).hasSize(64);
        assertThat(response.attestation().nonce()).isEqualTo(request.nonce());
        assertThat(response.attestation().signature()).isNotBlank();
    }
    @Test void neverSignsFailedReport() {
        ResourceVerificationService verification = mock(ResourceVerificationService.class);
        when(verification.verify(any())).thenReturn(new ResourceVerificationReport(false, List.of(), List.of(),
                List.of(new ResourceVerificationReport.VerificationIssue("KEYWORD_NOT_FOUND", "x", "x"))));
        assertThat(new ResourceCertificationService(verification, properties(), new ObjectMapper()).certify(request()).attestation()).isNull();
    }
    @Test void signatureCoversTheCanonicalAttestation() throws Exception {
        ResourceVerificationService verification = mock(ResourceVerificationService.class);
        when(verification.verify(any())).thenReturn(new ResourceVerificationReport(true,
                List.of(new ResourceVerificationReport.VerifiedResource("common.robot", "a".repeat(64))),
                List.of(new ResourceVerificationReport.VerifiedKeyword("Aller", true, List.of())), List.of()));
        var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        RobotRunnerProperties properties = new RobotRunnerProperties();
        properties.setRunnerId("runner-a"); properties.setImageDigest("sha256:" + "a".repeat(64));
        properties.setSigningKeyId("key-a"); properties.setSigningPrivateKey(Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()));
        properties.setCertificationTtl(Duration.ofMinutes(5));
        var attestation = new ResourceCertificationService(verification, properties, new ObjectMapper()).certify(request()).attestation();
        assertThat(attestation.manifestHash()).hasSize(64).matches("[0-9a-f]{64}");
        var unsigned = new com.scholarmba.robotrunner.model.ResourceCertificationAttestation(attestation.projectId(),
                attestation.configurationVersion(), attestation.manifestHash(), attestation.runnerId(), attestation.verifierVersion(),
                attestation.imageDigest(), attestation.verifiedAt(), attestation.expiresAt(), attestation.nonce(),
                attestation.resources(), attestation.keywords(), attestation.keyId(), null);
        Signature signature = Signature.getInstance("Ed25519"); signature.initVerify(pair.getPublic());
        signature.update(canonicalMapper().writeValueAsBytes(unsigned));
        assertThat(signature.verify(Base64.getDecoder().decode(attestation.signature()))).isTrue();
    }
    @Test void canonicalAttestationSerializesInstantsAsStableIso8601Text() throws Exception {
        var value = new com.scholarmba.robotrunner.model.ResourceCertificationAttestation(UUID.fromString("00000000-0000-0000-0000-000000000001"),
                7, "a".repeat(64), "runner-a", "1", "sha256:" + "b".repeat(64),
                java.time.Instant.parse("2026-01-02T03:04:05Z"), java.time.Instant.parse("2026-01-02T03:19:05Z"),
                "nonce", List.of(), List.of(), "key-a", null);
        String json = canonicalMapper().writeValueAsString(value);
        assertThat(json).contains("\"verifiedAt\":\"2026-01-02T03:04:05Z\"")
                .contains("\"expiresAt\":\"2026-01-02T03:19:05Z\"")
                .doesNotContain("\"verifiedAt\":1735787045");
    }
    @Test void rejectsMissingPrivateKey() {
        ResourceVerificationService verification = mock(ResourceVerificationService.class);
        when(verification.verify(any())).thenReturn(new ResourceVerificationReport(true, List.of(), List.of(), List.of()));
        RobotRunnerProperties properties = properties(); properties.setSigningPrivateKey("");
        assertThatThrownBy(() -> new ResourceCertificationService(verification, properties, new ObjectMapper()).certify(request()))
                .isInstanceOf(ResourceVerificationUnavailableException.class);
    }
    @Test void rejectsInvalidPrivateKeyAndUnconfiguredImageDigest() {
        ResourceVerificationService verification = mock(ResourceVerificationService.class);
        when(verification.verify(any())).thenReturn(new ResourceVerificationReport(true, List.of(), List.of(), List.of()));
        RobotRunnerProperties invalidKey = properties(); invalidKey.setSigningPrivateKey("not-base64");
        assertThatThrownBy(() -> new ResourceCertificationService(verification, invalidKey, new ObjectMapper()).certify(request()))
                .isInstanceOfSatisfying(ResourceVerificationUnavailableException.class,
                        exception -> assertThat(exception.reason()).isEqualTo("signing_key_invalid"));
        RobotRunnerProperties missingDigest = properties(); missingDigest.setImageDigest("unconfigured");
        assertThatThrownBy(() -> new ResourceCertificationService(verification, missingDigest, new ObjectMapper()).certify(request()))
                .isInstanceOfSatisfying(ResourceVerificationUnavailableException.class,
                        exception -> assertThat(exception.reason()).isEqualTo("image_digest_unconfigured"));
    }
    private RobotRunnerProperties properties() {
        try {
            var generator = KeyPairGenerator.getInstance("Ed25519"); var pair = generator.generateKeyPair();
            RobotRunnerProperties p = new RobotRunnerProperties(); p.setRunnerId("runner-a"); p.setImageDigest("sha256:" + "a".repeat(64));
            p.setSigningKeyId("key-a"); p.setSigningPrivateKey(Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()));
            p.setCertificationTtl(Duration.ofMinutes(5)); return p;
        } catch (Exception e) { throw new AssertionError(e); }
    }
    private ResourceCertificationRequest request() {
        return new ResourceCertificationRequest(UUID.randomUUID(), 2, Base64.getEncoder().encodeToString(new byte[32]),
                new ResourceVerificationRequest(List.of(new ResourceVerificationRequest.ResourceExpectation("common.robot")),
                        List.of(new ResourceVerificationRequest.KeywordExpectation("Aller", List.of()))));
    }
    private ObjectMapper canonicalMapper() {
        return new ObjectMapper().findAndRegisterModules()
                .configure(com.fasterxml.jackson.databind.MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
                .configure(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
                .configure(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);
    }
}
