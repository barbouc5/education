package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.robot.catalog.project.LogicalCatalogSnapshot;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.scholarmba.ai.robot.specification.DeterministicRobotMapping;
import com.scholarmba.ai.robot.specification.DeterministicScenarioDefinition;
import com.scholarmba.ai.robot.specification.RobotPlanAssemblyResult;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Versioned server-only proof for a deterministic preview; never accepted from an HTTP client. */
public record DeterministicPreviewEvidence(
        int schemaVersion,
        UUID id,
        UUID projectId,
        ActorIdentity actor,
        String generationMode,
        Instant createdAt,
        Instant expiresAt,
        String scenarioName,
        String businessDescription,
        List<DeterministicScenarioDefinition.Step> structuredSteps,
        long catalogConfigurationVersion,
        String catalogHash,
        String certificationManifestHash,
        String certificationAttestationHash,
        Instant certificationVerifiedAt,
        Instant certificationExpiresAt,
        String registryVersion,
        String mappingRulesetVersion,
        String integrityKeyId,
        DeterministicRobotMapping mapping,
        RobotPlanAssemblyResult assembly,
        @JsonInclude(JsonInclude.Include.NON_NULL) LogicalCatalogSnapshot logicalCatalog) {
    /** Historical schema 1 constructor. Omitting logicalCatalog preserves the original canonical HMAC bytes. */
    public DeterministicPreviewEvidence(int schemaVersion, UUID id, UUID projectId, ActorIdentity actor,
            String generationMode, Instant createdAt, Instant expiresAt, String scenarioName, String businessDescription,
            List<DeterministicScenarioDefinition.Step> structuredSteps, long catalogConfigurationVersion, String catalogHash,
            String certificationManifestHash, String certificationAttestationHash, Instant certificationVerifiedAt,
            Instant certificationExpiresAt, String registryVersion, String mappingRulesetVersion, String integrityKeyId,
            DeterministicRobotMapping mapping, RobotPlanAssemblyResult assembly) {
        this(schemaVersion, id, projectId, actor, generationMode, createdAt, expiresAt, scenarioName, businessDescription,
                structuredSteps, catalogConfigurationVersion, catalogHash, certificationManifestHash, certificationAttestationHash,
                certificationVerifiedAt, certificationExpiresAt, registryVersion, mappingRulesetVersion, integrityKeyId,
                mapping, assembly, null);
    }

    public DeterministicPreviewEvidence {
        structuredSteps = List.copyOf(structuredSteps);
    }
}
