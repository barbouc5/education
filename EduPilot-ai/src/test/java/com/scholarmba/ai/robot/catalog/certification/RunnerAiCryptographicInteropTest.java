package com.scholarmba.ai.robot.catalog.certification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.robotrunner.config.RobotRunnerProperties;
import com.scholarmba.robotrunner.model.ResourceCertificationRequest;
import com.scholarmba.robotrunner.model.ResourceVerificationReport;
import com.scholarmba.robotrunner.model.ResourceVerificationRequest;
import com.scholarmba.robotrunner.service.ResourceCertificationService;
import com.scholarmba.robotrunner.service.ResourceVerificationService;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.spec.NamedParameterSpec;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Contract test: the attestation is signed by the Runner service and verified by the AI service. */
class RunnerAiCryptographicInteropTest {
    private static final UUID PROJECT = UUID.fromString("00000000-0000-0000-0000-000000004242");
    private static final String DIGEST = "sha256:" + "a".repeat(64);

    @Test void runnerSignedAttestationIsAcceptedByAiWithoutChangingCanonicalPayload() throws Exception {
        KeyPair pair = deterministicTestKey();
        ResourceCertificationRequest request = request();
        ResourceCertificationService runner = runner(pair);
        var runnerAttestation = runner.certify(request).attestation();
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        RunnerCertification aiAttestation = mapper.readValue(mapper.writeValueAsBytes(runnerAttestation), RunnerCertification.class);
        CertificationVerifier verifier = verifier(pair);
        Map<String, Object> manifest = mapper.convertValue(request.manifest(), Map.class);

        assertThat(verifier.canonicalBytes(unsigned(aiAttestation))).isEqualTo(canonicalRunnerBytes(unsigned(runnerAttestation), mapper));
        verifier.verify(aiAttestation, PROJECT, 7, request.nonce(), manifest);
    }

    @Test void aiRejectsEveryCriticalAttestationAlteration() throws Exception {
        KeyPair pair = deterministicTestKey();
        ResourceCertificationRequest request = request();
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        RunnerCertification signed = mapper.readValue(mapper.writeValueAsBytes(runner(pair).certify(request).attestation()), RunnerCertification.class);
        CertificationVerifier verifier = verifier(pair);
        Map<String, Object> manifest = mapper.convertValue(request.manifest(), Map.class);

        assertRejected(verifier, new RunnerCertification(signed.projectId(), signed.configurationVersion(), signed.manifestHash(), signed.runnerId(), signed.verifierVersion(), signed.imageDigest(), signed.verifiedAt(), signed.expiresAt(), signed.nonce(), List.of(new RunnerCertification.Resource("common.robot", "b".repeat(64))), signed.keywords(), signed.keyId(), signed.signature()), request, manifest);
        assertRejected(verifier, new RunnerCertification(PROJECT, 8, signed.manifestHash(), signed.runnerId(), signed.verifierVersion(), signed.imageDigest(), signed.verifiedAt(), signed.expiresAt(), signed.nonce(), signed.resources(), signed.keywords(), signed.keyId(), signed.signature()), request, manifest);
        assertRejected(verifier, new RunnerCertification(UUID.randomUUID(), signed.configurationVersion(), signed.manifestHash(), signed.runnerId(), signed.verifierVersion(), signed.imageDigest(), signed.verifiedAt(), signed.expiresAt(), signed.nonce(), signed.resources(), signed.keywords(), signed.keyId(), signed.signature()), request, manifest);
        assertRejected(verifier, new RunnerCertification(signed.projectId(), signed.configurationVersion(), signed.manifestHash(), "other-runner", signed.verifierVersion(), signed.imageDigest(), signed.verifiedAt(), signed.expiresAt(), signed.nonce(), signed.resources(), signed.keywords(), signed.keyId(), signed.signature()), request, manifest);
        assertRejected(verifier, new RunnerCertification(signed.projectId(), signed.configurationVersion(), signed.manifestHash(), signed.runnerId(), signed.verifierVersion(), signed.imageDigest(), signed.verifiedAt(), signed.expiresAt(), "other", signed.resources(), signed.keywords(), signed.keyId(), signed.signature()), request, manifest);
        assertRejected(verifier, new RunnerCertification(signed.projectId(), signed.configurationVersion(), signed.manifestHash(), signed.runnerId(), signed.verifierVersion(), signed.imageDigest(), signed.verifiedAt(), java.time.Instant.EPOCH, signed.nonce(), signed.resources(), signed.keywords(), signed.keyId(), signed.signature()), request, manifest);
        assertRejected(verifier, new RunnerCertification(signed.projectId(), signed.configurationVersion(), signed.manifestHash(), signed.runnerId(), signed.verifierVersion(), signed.imageDigest(), signed.verifiedAt(), signed.expiresAt(), signed.nonce(), signed.resources(), signed.keywords(), signed.keyId(), signed.signature().substring(1) + "A"), request, manifest);
        assertThatThrownBy(() -> verifier(deterministicOtherTestKey()).verify(signed, PROJECT, 7, request.nonce(), manifest))
                .isInstanceOf(CertificationVerifier.CertificationRejected.class);
        assertThatThrownBy(() -> verifier.verify(signed, PROJECT, 7, request.nonce(), Map.of("resources", List.of(), "keywords", List.of())))
                .isInstanceOf(CertificationVerifier.CertificationRejected.class);
    }

    @Test void verifiedExecutionHmacCanonicalFormIsIdenticalAcrossAiAndRunner() {
        String secret = "interop-runner-secret";
        UUID authorization = UUID.randomUUID();
        java.time.Instant issued = java.time.Instant.parse("2026-10-22T12:00:00Z");
        var resources = List.of(new com.scholarmba.ai.robot.execution.dto.VerifiedRobotExecutionSpec.ResourceExpectation(
                "nested/common.robot", "b".repeat(64)));
        var unsigned = new com.scholarmba.ai.robot.execution.dto.VerifiedRobotExecutionRequest(1, authorization,
                issued, issued.plusSeconds(30), "scenario.robot", "a".repeat(64), 42, resources,
                DIGEST, "http://web", "");
        String signature = com.scholarmba.ai.robot.execution.client.VerifiedRequestSignature.sign(unsigned, secret);
        var runnerRequest = new com.scholarmba.robotrunner.model.VerifiedExecutionRequest(1, authorization,
                issued, issued.plusSeconds(30), "scenario.robot", "a".repeat(64), 42,
                List.of(new com.scholarmba.robotrunner.model.VerifiedExecutionRequest.ResourceExpectation(
                        "nested/common.robot", "b".repeat(64))), DIGEST, "http://web", signature);

        assertThat(com.scholarmba.robotrunner.service.VerifiedRequestSignature.valid(runnerRequest, secret)).isTrue();
        assertThat(com.scholarmba.robotrunner.service.VerifiedRequestSignature.valid(runnerRequest, "other-secret")).isFalse();
    }

    private void assertRejected(CertificationVerifier verifier, RunnerCertification value, ResourceCertificationRequest request, Map<String, Object> manifest) {
        assertThatThrownBy(() -> verifier.verify(value, PROJECT, 7, request.nonce(), manifest)).isInstanceOf(CertificationVerifier.CertificationRejected.class);
    }
    private ResourceCertificationService runner(KeyPair pair) {
        ResourceVerificationService physical = mock(ResourceVerificationService.class);
        when(physical.verify(org.mockito.ArgumentMatchers.any())).thenReturn(new ResourceVerificationReport(true,
                List.of(new ResourceVerificationReport.VerifiedResource("common.robot", "a".repeat(64))),
                List.of(new ResourceVerificationReport.VerifiedKeyword("Aller a la page EduPilot", true, List.of("path"))), List.of()));
        RobotRunnerProperties p = new RobotRunnerProperties(); p.setRunnerId("runner-contract"); p.setVerifierVersion("1"); p.setImageDigest(DIGEST); p.setSigningKeyId("test-ed25519-v1"); p.setSigningPrivateKey(Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded())); p.setCertificationTtl(Duration.ofMinutes(5));
        return new ResourceCertificationService(physical, p, new ObjectMapper());
    }
    private CertificationVerifier verifier(KeyPair pair) {
        CertificationProperties p = new CertificationProperties(); p.setRunnerId("runner-contract"); p.setImageDigest(DIGEST); p.setKeyId("test-ed25519-v1"); p.setPublicKey(Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()));
        return new CertificationVerifier(p, new ObjectMapper());
    }
    private ResourceCertificationRequest request() {
        return new ResourceCertificationRequest(PROJECT, 7, Base64.getEncoder().encodeToString(new byte[32]), new ResourceVerificationRequest(List.of(new ResourceVerificationRequest.ResourceExpectation("common.robot")), List.of(new ResourceVerificationRequest.KeywordExpectation("Aller a la page EduPilot", List.of(new ResourceVerificationRequest.ArgumentExpectation("path"))))));
    }
    private KeyPair deterministicTestKey() throws Exception {
        SecureRandom random = SecureRandom.getInstance("SHA1PRNG"); random.setSeed("EduPilot-4.3.3.4.2-test-key".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519"); generator.initialize(new NamedParameterSpec("Ed25519"), random); return generator.generateKeyPair();
    }
    private KeyPair deterministicOtherTestKey() throws Exception {
        SecureRandom random = SecureRandom.getInstance("SHA1PRNG"); random.setSeed("EduPilot-4.3.3.4.2-other-test-key".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519"); generator.initialize(new NamedParameterSpec("Ed25519"), random); return generator.generateKeyPair();
    }
    private RunnerCertification unsigned(RunnerCertification value) { return new RunnerCertification(value.projectId(), value.configurationVersion(), value.manifestHash(), value.runnerId(), value.verifierVersion(), value.imageDigest(), value.verifiedAt(), value.expiresAt(), value.nonce(), value.resources(), value.keywords(), value.keyId(), null); }
    private com.scholarmba.robotrunner.model.ResourceCertificationAttestation unsigned(com.scholarmba.robotrunner.model.ResourceCertificationAttestation value) { return new com.scholarmba.robotrunner.model.ResourceCertificationAttestation(value.projectId(), value.configurationVersion(), value.manifestHash(), value.runnerId(), value.verifierVersion(), value.imageDigest(), value.verifiedAt(), value.expiresAt(), value.nonce(), value.resources(), value.keywords(), value.keyId(), null); }
    private byte[] canonicalRunnerBytes(Object value, ObjectMapper mapper) throws Exception { return mapper.copy().findAndRegisterModules().configure(com.fasterxml.jackson.databind.MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true).configure(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true).configure(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false).writeValueAsBytes(value); }
}
