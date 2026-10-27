package com.scholarmba.ai.robot.scenario.preparation;

import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.preview.PreviewEvidence;
import com.scholarmba.ai.robot.preview.DeterministicPreviewEvidence;
import com.scholarmba.ai.robot.specification.RobotPlanAssemblyResult;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.scenario.persistence.*;
import java.time.Instant;
import java.util.UUID;

public final class PreparationContracts {
    private PreparationContracts() { }
    public record Provenance(UUID versionId, UUID projectId, UUID previewId, ActorIdentity actor,
            String evidenceJson, String integrityHash, UUID consumedScenarioId, UUID consumedVersionId,
            Instant consumedAt, String previewHash, Instant previewExpiresAt, String previewRequestHash) {
        public Provenance(UUID versionId, UUID projectId, UUID previewId, ActorIdentity actor,
                String evidenceJson, String integrityHash, UUID consumedScenarioId, UUID consumedVersionId,
                Instant consumedAt, String previewHash) {
            this(versionId, projectId, previewId, actor, evidenceJson, integrityHash, consumedScenarioId,
                    consumedVersionId, consumedAt, previewHash, null, null);
        }
    }
    public record VerifiedDraft(StoredRobotScenario scenario, StoredRobotScenarioVersion version,
            PreviewEvidence evidence, DeterministicPreviewEvidence deterministicEvidence,
            ProjectRobotCatalogSnapshot catalog, String contentHash) {
        public RobotPlanAssemblyResult assembly() {
            return deterministicEvidence != null ? deterministicEvidence.assembly() : evidence.assembly();
        }
        public VerifiedDraft(StoredRobotScenario scenario, StoredRobotScenarioVersion version,
                PreviewEvidence evidence, ProjectRobotCatalogSnapshot catalog, String contentHash) {
            this(scenario, version, evidence, null, catalog, contentHash);
        }
    }
    public record Review(UUID projectId, UUID scenarioId, UUID versionId, String businessName,
            String businessDescription, RobotPlan plan,
            @JsonInclude(JsonInclude.Include.NON_NULL) PreviewEvidence provenance,
            @JsonInclude(JsonInclude.Include.NON_NULL) DeterministicPreviewEvidence deterministicProvenance,
            @JsonInclude(JsonInclude.Include.NON_NULL) String generationMode, String contentHash) {
        public Review(UUID projectId, UUID scenarioId, UUID versionId, String businessName,
                String businessDescription, RobotPlan plan, PreviewEvidence provenance, String contentHash) {
            this(projectId, scenarioId, versionId, businessName, businessDescription, plan, provenance, null, null, contentHash);
        }
    }
    public record BusinessValidation(UUID id, UUID projectId, UUID scenarioId, UUID versionId,
            String contentHash, ActorIdentity actor, String idempotencyKey, String requestHash, Instant validatedAt) { }
    public record ValidationRow(BusinessValidation validation, String integrityHash) { }
    public record SourcePreparation(UUID projectId, UUID scenarioId, UUID versionId, UUID validationId,
            String contentHash, ActorIdentity actor, String requestHash, String sourceSha256, long sourceBytes,
            String generatorVersion, String certificationHash, Instant preparedAt) { }
    public record PreparationRow(SourcePreparation preparation, String integrityHash) { }
}
