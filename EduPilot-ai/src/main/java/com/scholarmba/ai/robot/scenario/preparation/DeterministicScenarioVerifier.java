package com.scholarmba.ai.robot.scenario.preparation;

import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.preview.*;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.util.UUID;
import static com.scholarmba.ai.robot.scenario.preparation.PreparationContracts.*;

/** Called inside the caller's transaction. Expired consumed previews remain valid historical provenance. */
@Service
public class DeterministicScenarioVerifier {
    private final CurrentActorProvider actors;
    private final ProjectAuthorizationService permissions;
    private final ScenarioPreparationRepository preparation;
    private final RobotScenarioPersistenceRepository scenarios;
    private final PreviewValidationService validation;
    private final PreviewCodec codec;
    private final DeterministicPreviewCodec deterministicCodec;
    private final DeterministicPreviewProofVerifier deterministicProofs;
    private final DeterministicPreviewSemanticValidator deterministicSemantic;

    @Autowired
    public DeterministicScenarioVerifier(CurrentActorProvider actors, ProjectAuthorizationService permissions,
            ScenarioPreparationRepository preparation, RobotScenarioPersistenceRepository scenarios,
            PreviewValidationService validation, PreviewCodec codec, DeterministicPreviewCodec deterministicCodec,
            DeterministicPreviewProofVerifier deterministicProofs,
            DeterministicPreviewSemanticValidator deterministicSemantic) {
        this.actors = actors; this.permissions = permissions; this.preparation = preparation;
        this.scenarios = scenarios; this.validation = validation; this.codec = codec;
        this.deterministicCodec = deterministicCodec;
        this.deterministicProofs = deterministicProofs;
        this.deterministicSemantic = deterministicSemantic;
    }

    /** Compatibility constructor for IA-only fixtures and historical proof tests. */
    public DeterministicScenarioVerifier(CurrentActorProvider actors, ProjectAuthorizationService permissions,
            ScenarioPreparationRepository preparation, RobotScenarioPersistenceRepository scenarios,
            PreviewValidationService validation, PreviewCodec codec) {
        this.actors = actors; this.permissions = permissions; this.preparation = preparation;
        this.scenarios = scenarios; this.validation = validation; this.codec = codec;
        this.deterministicCodec = null;
        this.deterministicProofs = null;
        this.deterministicSemantic = null;
    }
    public ActorIdentity authorize(UUID project, ProjectAuthorizationService.Permission permission) {
        var actor = actors.currentActor();
        permissions.require(actor, project, ProjectAuthorizationService.Permission.PROJECT_ACCESS);
        if (permission != ProjectAuthorizationService.Permission.PROJECT_ACCESS) permissions.require(actor, project, permission);
        return actor;
    }
    public VerifiedDraft verify(UUID project, UUID scenarioId, UUID versionId) {
        // Same first locks as 6.3.5; the project lock serializes concurrent catalogue mutations.
        lock(project, scenarioId, versionId);
        return verifyLocked(project, scenarioId, versionId, RobotScenarioVersionPublicationStatus.DRAFT, true, false);
    }
    public VerifiedDraft verifyForBusiness(UUID project, UUID scenarioId, UUID versionId) {
        lock(project, scenarioId, versionId);
        return verifyLocked(project, scenarioId, versionId, RobotScenarioVersionPublicationStatus.DRAFT, false, false);
    }
    public void recheckBusinessCatalog(UUID project, VerifiedDraft draft) {
        if (draft.deterministicEvidence() != null && draft.deterministicEvidence().schemaVersion() == 2) {
            deterministicSemantic.validate(draft.deterministicEvidence(), project, validation.designCatalog(project));
        } else {
            validation.catalog(project);
        }
    }
    /** Execution gate: same provenance and current V4 checks, but only for an immutable published version. */
    public VerifiedDraft verifyPublished(UUID project, UUID scenarioId, UUID versionId) {
        lock(project, scenarioId, versionId);
        return verifyLocked(project, scenarioId, versionId, RobotScenarioVersionPublicationStatus.PUBLISHED, true, false);
    }
    public void lock(UUID project, UUID scenarioId, UUID versionId) {
        validation.lock(project);
        preparation.lockScenarioAndVersion(project, scenarioId, versionId);
    }
    /** Only used to finish an already persisted V11 reservation; never admits a new command. */
    public VerifiedDraft verifyAdmittedPublication(UUID project, UUID scenario, UUID version) {
        lock(project, scenario, version);
        return verifyLocked(project, scenario, version, RobotScenarioVersionPublicationStatus.DRAFT, true, true);
    }
    private VerifiedDraft verifyLocked(UUID project, UUID scenarioId, UUID versionId,
                                       RobotScenarioVersionPublicationStatus requiredStatus, boolean technical, boolean alreadyAdmitted) {
        var scenario = scenarios.findScenario(project, scenarioId).orElseThrow(() -> error(404, "SCENARIO_NOT_FOUND"));
        var version = scenarios.findVersionById(project, versionId).orElseThrow(() -> error(404, "SCENARIO_VERSION_NOT_FOUND"));
        if (!version.scenarioId().equals(scenarioId) || !version.projectId().equals(project) || !scenario.projectId().equals(project))
            throw error(404, "SCENARIO_VERSION_NOT_FOUND");
        if (!alreadyAdmitted && scenario.status() != RobotScenarioStatus.ACTIVE) throw error(409, "SCENARIO_ARCHIVED");
        if (version.publicationStatus() != requiredStatus) throw error(409,
                requiredStatus == RobotScenarioVersionPublicationStatus.DRAFT
                        ? "SCENARIO_VERSION_NOT_DRAFT" : "SCENARIO_VERSION_NOT_PUBLISHED");
        var provenance = preparation.provenance(project, versionId).orElseThrow(() -> error(409, "DETERMINISTIC_PROVENANCE_REQUIRED"));
        JsonNode proofType = codec.decode(provenance.evidenceJson(), JsonNode.class);
        if (proofType != null && "DETERMINISTIC".equals(proofType.path("generationMode").asText()))
            return verifyDeterministic(project, scenarioId, versionId, scenario, version, provenance, technical);

        var evidence = codec.decode(provenance.evidenceJson(), PreviewEvidence.class);
        if (!versionId.equals(provenance.versionId()) || !project.equals(provenance.projectId())
                || !project.equals(evidence.projectId()) || !provenance.previewId().equals(evidence.id())
                || !provenance.actor().equals(evidence.actor()) || !codec.hash(evidence).equals(provenance.integrityHash())
                || !provenance.integrityHash().equals(provenance.previewHash()) || provenance.consumedAt() == null
                || !scenarioId.equals(provenance.consumedScenarioId()) || !versionId.equals(provenance.consumedVersionId()))
            throw error(409, "SCENARIO_PROVENANCE_INTEGRITY_INVALID");
        RobotPlan storedPlan = codec.decode(version.robotPlanJson(), RobotPlan.class);
        if (evidence.assembly() == null || !storedPlan.equals(evidence.assembly().plan())) throw error(409, "SCENARIO_PLAN_INTEGRITY_INVALID");
        if (version.catalogConfigurationVersion() != evidence.assembly().catalogConfigurationVersion()) throw error(409, "SCENARIO_CATALOG_VERSION_STALE");
        var catalog = validation.catalog(project); // Includes current V4 signature and physical-proof checks.
        validation.validate(evidence, catalog); // Rebuilds mapping/plan/traces using a fresh coherent snapshot.
        var content = new ValidatedContent(1, project, scenarioId, versionId, scenario.businessName(), version.businessDescription(),
                storedPlan, version.catalogConfigurationVersion(), provenance.integrityHash());
        return new VerifiedDraft(scenario, version, evidence, null, catalog, codec.hash(content));
    }

    private VerifiedDraft verifyDeterministic(UUID project, UUID scenarioId, UUID versionId,
            StoredRobotScenario scenario, StoredRobotScenarioVersion version, Provenance provenance, boolean technical) {
        if (deterministicCodec == null || deterministicProofs == null || deterministicSemantic == null)
            throw error(409, "DETERMINISTIC_PROVENANCE_VERIFIER_UNAVAILABLE");
        var evidence = deterministicCodec.decode(provenance.evidenceJson(), DeterministicPreviewEvidence.class);
        var stored = new StoredPreview(provenance.previewId(), provenance.projectId(), provenance.actor().id(),
                provenance.actor().origin().name(), provenance.previewExpiresAt(), provenance.evidenceJson(),
                provenance.previewHash(), provenance.previewRequestHash(), provenance.consumedScenarioId(),
                provenance.consumedVersionId(), provenance.consumedAt());
        deterministicProofs.verifyConsumed(stored, project, evidence.actor(), scenarioId, versionId);
        if (!versionId.equals(provenance.versionId()) || !project.equals(provenance.projectId())
                || !provenance.actor().equals(evidence.actor())
                || !provenance.integrityHash().equals(provenance.previewHash())
                || !project.equals(evidence.projectId()) || version.catalogConfigurationVersion() != evidence.catalogConfigurationVersion())
            throw error(409, "SCENARIO_PROVENANCE_INTEGRITY_INVALID");
        RobotPlan storedPlan = codec.decode(version.robotPlanJson(), RobotPlan.class);
        if (evidence.assembly() == null || !storedPlan.equals(evidence.assembly().plan()))
            throw error(409, "SCENARIO_PLAN_INTEGRITY_INVALID");
        var catalog = !technical && evidence.schemaVersion() == 2 ? validation.designCatalog(project) : validation.catalog(project);
        var verified = deterministicSemantic.validate(evidence, project, catalog);
        var content = new ValidatedContent(1, project, scenarioId, versionId, scenario.businessName(),
                version.businessDescription(), storedPlan, version.catalogConfigurationVersion(), provenance.integrityHash());
        return new VerifiedDraft(scenario, version, null, evidence, catalog, codec.hash(content));
    }
    public void requireHash(VerifiedDraft draft, String expectedHash) {
        if (expectedHash == null || !expectedHash.matches("[0-9a-f]{64}")) throw error(400, "INVALID_CONTENT_HASH");
        if (!draft.contentHash().equals(expectedHash)) throw error(409, "SCENARIO_REVIEW_STALE");
    }
    public void recheckCatalog(UUID project) { validation.catalog(project); }
    private record ValidatedContent(int schemaVersion, UUID projectId, UUID scenarioId, UUID versionId,
            String businessName, String businessDescription, RobotPlan plan, long catalogVersion, String provenanceHash) { }
    private static PreviewException error(int status, String code) { return new PreviewException(status, code); }
}
