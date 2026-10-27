package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.project.security.ActorIdentity;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeterministicPreviewProofVerifierTest {
    final DeterministicPreviewCodec codec = new DeterministicPreviewCodec(new ObjectMapper(), "test-v1",
            "deterministic-preview-integrity-key-material-32-bytes-minimum");
    final DeterministicPreviewProofVerifier verifier = new DeterministicPreviewProofVerifier(codec);

    DeterministicPreviewEvidence evidence(Instant expires) {
        var step = new com.scholarmba.ai.robot.specification.DeterministicScenarioDefinition.Step(
                com.scholarmba.ai.robot.specification.BusinessCapabilityType.SHELL_VERIFICATION, java.util.Map.of());
        var definition = new com.scholarmba.ai.robot.specification.DeterministicScenarioDefinition("Test", java.util.List.of(step));
        var registry = new com.scholarmba.ai.robot.specification.RobotCapabilityRegistry();
        var mapping = new com.scholarmba.ai.robot.specification.DeterministicScenarioMappingService(registry,
                new com.scholarmba.ai.robot.service.RobotPlanValidator()).map(definition, CATALOG);
        var assembly = new com.scholarmba.ai.robot.specification.DeterministicRobotPlanAssembler(registry,
                new com.scholarmba.ai.robot.service.RobotPlanValidator()).assemble(definition, mapping, CATALOG);
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        return new DeterministicPreviewEvidence(1, UUID.randomUUID(), PROJECT, ACTOR, "DETERMINISTIC", now,
                expires, "Test", null, java.util.List.of(step), CATALOG.configurationVersion(), CODEC.hash(CATALOG),
                "b".repeat(64), "a".repeat(64), now, now.plusSeconds(900), mapping.registryVersion(),
                mapping.mappingRulesetVersion(), "test-v1", mapping, assembly);
    }

    StoredPreview row(DeterministicPreviewEvidence evidence, String mac, Instant rowExpiry, Instant consumedAt) {
        return new StoredPreview(evidence.id(), evidence.projectId(), ACTOR.id(), ACTOR.origin().name(), rowExpiry,
                codec.encode(evidence), mac, null, null, null, consumedAt);
    }

    @Test void authenticatesProjectActorAndUnconsumedState() {
        var evidence = evidence(Instant.now().plusSeconds(600));
        var row = row(evidence, codec.authenticate(evidence), evidence.expiresAt(), null);
        assertThat(verifier.verify(row, PROJECT, ACTOR, Instant.now())).isEqualTo(evidence);
        assertThatThrownBy(() -> verifier.verify(row, UUID.randomUUID(), ACTOR, Instant.now()))
                .hasMessage("PREVIEW_NOT_FOUND");
        assertThatThrownBy(() -> verifier.verify(row, PROJECT,
                new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.SIMULATED), Instant.now()))
                .hasMessage("DETERMINISTIC_PREVIEW_INTEGRITY_INVALID");
    }

    @Test void rejectsExpiredConsumedAndTamperedProofs() {
        var now = Instant.now();
        var expired = evidence(now.minusSeconds(1));
        assertThatThrownBy(() -> verifier.verify(row(expired, codec.authenticate(expired), expired.expiresAt(), null),
                PROJECT, ACTOR, now)).hasMessage("PREVIEW_EXPIRED");

        var valid = evidence(now.plusSeconds(600));
        assertThatThrownBy(() -> verifier.verify(row(valid, codec.authenticate(valid), valid.expiresAt(), now),
                PROJECT, ACTOR, now)).hasMessage("PREVIEW_ALREADY_CONSUMED");
        assertThatThrownBy(() -> verifier.verify(row(valid, "0".repeat(64), valid.expiresAt(), null),
                PROJECT, ACTOR, now)).hasMessage("DETERMINISTIC_PREVIEW_INTEGRITY_INVALID");
    }

    @Test void acceptsConfiguredPreviousKeyAndRejectsUnknownKeyId() {
        var oldKey = "deterministic-preview-integrity-key-material-32-bytes-minimum";
        var oldCodec = new DeterministicPreviewCodec(new ObjectMapper(), "old-v1", oldKey);
        var oldProof = evidenceWithKey(Instant.now().plusSeconds(600), "old-v1");
        String oldMac = oldCodec.authenticate(oldProof);
        String previousKeys = "old-v1=" + java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(oldKey.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var rotated = new DeterministicPreviewCodec(new ObjectMapper(), "new-v2",
                "new-deterministic-preview-integrity-key-32-bytes", previousKeys);
        var rotatedVerifier = new DeterministicPreviewProofVerifier(rotated);
        assertThat(rotatedVerifier.verify(row(oldProof, oldMac, oldProof.expiresAt(), null), PROJECT, ACTOR,
                Instant.now())).isEqualTo(oldProof);

        var noPrevious = new DeterministicPreviewProofVerifier(new DeterministicPreviewCodec(new ObjectMapper(),
                "new-v2", "new-deterministic-preview-integrity-key-32-bytes"));
        assertThatThrownBy(() -> noPrevious.verify(row(oldProof, oldMac, oldProof.expiresAt(), null), PROJECT, ACTOR,
                Instant.now())).hasMessage("DETERMINISTIC_PREVIEW_KEY_UNKNOWN");
    }

    @Test void logicalProofExpiryStillBlocksConsumptionButPreservesConsumedProvenance() {
        var now = Instant.now();
        var base = evidence(now.plusSeconds(600));
        var logical = com.scholarmba.ai.robot.catalog.project.LogicalCatalogSnapshot.from(CATALOG);
        var proof = new DeterministicPreviewEvidence(2, base.id(), base.projectId(), base.actor(),
                base.generationMode(), now.minusSeconds(700), now.minusSeconds(100), base.scenarioName(),
                base.businessDescription(), base.structuredSteps(), base.catalogConfigurationVersion(), CODEC.hash(logical),
                null, null, null, null, base.registryVersion(), base.mappingRulesetVersion(),
                base.integrityKeyId(), base.mapping(), base.assembly(), logical);
        var mac = codec.authenticate(proof);
        assertThatThrownBy(() -> verifier.verify(row(proof, mac, proof.expiresAt(), null), PROJECT, ACTOR, now))
                .hasMessage("PREVIEW_EXPIRED");
        var scenarioId = UUID.randomUUID();
        var versionId = UUID.randomUUID();
        var consumed = new StoredPreview(proof.id(), PROJECT, ACTOR.id(), ACTOR.origin().name(), proof.expiresAt(),
                codec.encode(proof), mac, null, scenarioId, versionId, now.minusSeconds(200));
        assertThat(verifier.verifyConsumed(consumed, PROJECT, ACTOR, scenarioId, versionId)).isEqualTo(proof);
    }

    @Test void historicalProofKeepsItsCanonicalPayloadAndOriginalMac() throws Exception {
        var old = evidence(Instant.now().plusSeconds(600));
        String payload = codec.encode(old);
        assertThat(payload).doesNotContain("logicalCatalog");
        // Freeze the old schema's JSON shape before computing an independent historical MAC.
        var oldJson = (com.fasterxml.jackson.databind.node.ObjectNode) new ObjectMapper().readTree(payload);
        oldJson.remove("logicalCatalog");
        String oldCanonical = new PreviewCodec(new ObjectMapper()).encode(oldJson);
        assertThat(payload).isEqualTo(oldCanonical);
        var signer = javax.crypto.Mac.getInstance("HmacSHA256");
        signer.init(new javax.crypto.spec.SecretKeySpec("deterministic-preview-integrity-key-material-32-bytes-minimum".getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
        String historicalMac = java.util.HexFormat.of().formatHex(signer.doFinal(oldCanonical.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThat(verifier.verify(new StoredPreview(old.id(), PROJECT, ACTOR.id(), ACTOR.origin().name(), old.expiresAt(),
                oldCanonical, historicalMac, null, null, null, null), PROJECT, ACTOR, Instant.now())).isEqualTo(old);
    }

    DeterministicPreviewEvidence evidenceWithKey(Instant expires, String keyId) {
        var base = evidence(expires);
        return new DeterministicPreviewEvidence(base.schemaVersion(), base.id(), base.projectId(), base.actor(),
                base.generationMode(), base.createdAt(), base.expiresAt(), base.scenarioName(), base.businessDescription(),
                base.structuredSteps(), base.catalogConfigurationVersion(), base.catalogHash(), base.certificationManifestHash(),
                base.certificationAttestationHash(), base.certificationVerifiedAt(), base.certificationExpiresAt(),
                base.registryVersion(), base.mappingRulesetVersion(), keyId, base.mapping(), base.assembly());
    }
}
