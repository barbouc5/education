package com.scholarmba.ai.robot.scenario.provenance;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.project.security.CurrentActorProvider;
import com.scholarmba.ai.project.security.ProjectAuthorizationService;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.preview.DeterministicPreviewCodec;
import com.scholarmba.ai.robot.preview.DeterministicPreviewEvidence;
import com.scholarmba.ai.robot.preview.DeterministicPreviewProofVerifier;
import com.scholarmba.ai.robot.preview.PreviewCodec;
import com.scholarmba.ai.robot.preview.PreviewEvidence;
import com.scholarmba.ai.robot.preview.PreviewException;
import com.scholarmba.ai.robot.preview.StoredPreview;
import com.scholarmba.ai.robot.scenario.persistence.RobotScenarioPersistenceRepository;
import com.scholarmba.ai.robot.scenario.persistence.StoredRobotScenarioVersion;
import com.scholarmba.ai.robot.scenario.preparation.PreparationContracts;
import com.scholarmba.ai.robot.scenario.preparation.ScenarioPreparationRepository;
import com.scholarmba.ai.robot.specification.RobotPlanAssemblyResult;
import com.scholarmba.ai.robot.specification.RobotPlanAssemblyStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

/** Archive reader, never an admission or certification check. No DML or external calls. */
@Service
public class ScenarioProvenanceService {
    private final CurrentActorProvider actors;
    private final ProjectAuthorizationService permissions;
    private final TestProjectRepository projects;
    private final RobotScenarioPersistenceRepository scenarios;
    private final ScenarioPreparationRepository preparation;
    private final PreviewCodec codec;
    private final DeterministicPreviewCodec deterministicCodec;
    private final DeterministicPreviewProofVerifier deterministicProofs;

    @Autowired
    public ScenarioProvenanceService(CurrentActorProvider actors, ProjectAuthorizationService permissions,
            TestProjectRepository projects, RobotScenarioPersistenceRepository scenarios,
            ScenarioPreparationRepository preparation, PreviewCodec codec,
            DeterministicPreviewCodec deterministicCodec, DeterministicPreviewProofVerifier deterministicProofs) {
        this.actors = actors;
        this.permissions = permissions;
        this.projects = projects;
        this.scenarios = scenarios;
        this.preparation = preparation;
        this.codec = codec;
        this.deterministicCodec = deterministicCodec;
        this.deterministicProofs = deterministicProofs;
    }

    /** Source-compatible constructor for existing IA proof tests. */
    public ScenarioProvenanceService(CurrentActorProvider actors, ProjectAuthorizationService permissions,
            TestProjectRepository projects, RobotScenarioPersistenceRepository scenarios,
            ScenarioPreparationRepository preparation, PreviewCodec codec) {
        this.actors = actors;
        this.permissions = permissions;
        this.projects = projects;
        this.scenarios = scenarios;
        this.preparation = preparation;
        this.codec = codec;
        this.deterministicCodec = null;
        this.deterministicProofs = null;
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Receipt read(UUID project, UUID scenarioId, UUID versionId) {
        permissions.require(actors.currentActor(), project, ProjectAuthorizationService.Permission.PROJECT_ACCESS);
        projects.findById(project).orElseThrow(() -> error(404, "PROJECT_NOT_FOUND"));
        var scenario = scenarios.findScenario(project, scenarioId).orElseThrow(() -> error(404, "SCENARIO_NOT_FOUND"));
        if (!project.equals(scenario.projectId()) || !scenarioId.equals(scenario.id())) throw error(404, "SCENARIO_NOT_FOUND");
        var version = scenarios.findVersionById(project, versionId).orElseThrow(() -> error(404, "SCENARIO_VERSION_NOT_FOUND"));
        if (!project.equals(version.projectId()) || !scenarioId.equals(version.scenarioId()) || !versionId.equals(version.id()))
            throw error(404, "SCENARIO_VERSION_NOT_FOUND");
        if (!scenarios.hasDeterministicProvenance(project, versionId))
            return new Receipt(project, scenarioId, versionId, Kind.HISTORICAL, null, null);
        if (version.publicationStatus() == com.scholarmba.ai.robot.scenario.persistence.RobotScenarioVersionPublicationStatus.DRAFT
                && preparation.hasUncompiledWork(project, versionId))
            return new Receipt(project, scenarioId, versionId, Kind.HISTORICAL, null, null);

        try {
            var p = preparation.provenance(project, versionId).orElseThrow(ScenarioProvenanceService::integrity);
            JsonNode proofType = codec.decode(p.evidenceJson(), JsonNode.class);
            if (proofType != null && "DETERMINISTIC".equals(proofType.path("generationMode").asText()))
                return readDeterministic(project, scenarioId, versionId, version, p);

            // The IA proof schema/hash path is deliberately unchanged for historical compatibility.
            var evidence = codec.decode(p.evidenceJson(), PreviewEvidence.class);
            var assembly = evidence.assembly();
            if (!versionId.equals(p.versionId()) || !project.equals(p.projectId()) || evidence.schemaVersion() != 1
                    || !project.equals(evidence.projectId()) || !p.previewId().equals(evidence.id())
                    || !p.actor().equals(evidence.actor()) || !codec.hash(evidence).equals(p.integrityHash())
                    || !p.integrityHash().equals(p.previewHash()) || p.consumedAt() == null
                    || !scenarioId.equals(p.consumedScenarioId()) || !versionId.equals(p.consumedVersionId())
                    || evidence.understanding() == null || evidence.validation() == null || !evidence.validation().complete()
                    || evidence.createdAt() == null || evidence.expiresAt() == null || !evidence.expiresAt().isAfter(evidence.createdAt())
                    || !hash(evidence.catalogHash()) || !hash(evidence.certificationHash())
                    || assembly == null || assembly.status() != RobotPlanAssemblyStatus.ASSEMBLED
                    || !project.equals(assembly.projectId()) || version.catalogConfigurationVersion() != assembly.catalogConfigurationVersion()
                    || !codec.decode(version.robotPlanJson(), RobotPlan.class).equals(assembly.plan())) throw integrity();
            return new Receipt(project, scenarioId, versionId, Kind.DETERMINISTIC, assembly, "AI");
        } catch (PreviewException | IllegalArgumentException | NullPointerException exception) {
            throw integrity();
        }
    }

    private Receipt readDeterministic(UUID project, UUID scenarioId, UUID versionId,
            StoredRobotScenarioVersion version, PreparationContracts.Provenance p) {
        if (deterministicCodec == null || deterministicProofs == null) throw integrity();
        var evidence = deterministicCodec.decode(p.evidenceJson(), DeterministicPreviewEvidence.class);
        var stored = storedPreview(p);
        deterministicProofs.verifyConsumed(stored, project, evidence.actor(), scenarioId, versionId);
        var assembly = evidence.assembly();
        if (!versionId.equals(p.versionId()) || !project.equals(p.projectId())
                || !scenarioId.equals(p.consumedScenarioId()) || !versionId.equals(p.consumedVersionId())
                || !p.actor().equals(evidence.actor()) || !p.integrityHash().equals(p.previewHash())
                || assembly == null || assembly.status() != RobotPlanAssemblyStatus.ASSEMBLED
                || !project.equals(assembly.projectId()) || !project.equals(evidence.projectId())
                || version.catalogConfigurationVersion() != evidence.catalogConfigurationVersion()
                || version.catalogConfigurationVersion() != assembly.catalogConfigurationVersion()
                || !codec.decode(version.robotPlanJson(), RobotPlan.class).equals(assembly.plan())
                || evidence.mapping() == null || !project.equals(evidence.mapping().projectId())
                || !evidence.mapping().registryVersion().equals(evidence.registryVersion())
                || !evidence.mapping().mappingRulesetVersion().equals(evidence.mappingRulesetVersion()))
            throw integrity();
        return new Receipt(project, scenarioId, versionId, Kind.DETERMINISTIC, assembly, evidence.schemaVersion() == 3 ? "HUMAN_STRUCTURED" : "DETERMINISTIC");
    }

    private static StoredPreview storedPreview(PreparationContracts.Provenance p) {
        return new StoredPreview(p.previewId(), p.projectId(), p.actor().id(), p.actor().origin().name(),
                p.previewExpiresAt(), p.evidenceJson(), p.previewHash(), p.previewRequestHash(),
                p.consumedScenarioId(), p.consumedVersionId(), p.consumedAt());
    }

    private static boolean hash(String value) { return value != null && value.matches("[0-9a-f]{64}"); }
    private static PreviewException integrity() { return error(409, "SCENARIO_PROVENANCE_INTEGRITY_INVALID"); }
    private static PreviewException error(int status, String code) { return new PreviewException(status, code); }
    public enum Kind { DETERMINISTIC, HISTORICAL }
    public record Receipt(UUID projectId, UUID scenarioId, UUID versionId, Kind kind,
            @JsonInclude(JsonInclude.Include.ALWAYS) RobotPlanAssemblyResult robotPlanAssembly,
            @JsonInclude(JsonInclude.Include.NON_NULL) String generationMode) {
        public Receipt(UUID projectId, UUID scenarioId, UUID versionId, Kind kind,
                RobotPlanAssemblyResult robotPlanAssembly) {
            this(projectId, scenarioId, versionId, kind, robotPlanAssembly, null);
        }
    }
}
