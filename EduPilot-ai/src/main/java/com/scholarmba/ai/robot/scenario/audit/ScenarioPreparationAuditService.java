package com.scholarmba.ai.robot.scenario.audit;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.robot.preview.*;
import com.scholarmba.ai.robot.scenario.persistence.RobotScenarioPersistenceRepository;
import com.scholarmba.ai.robot.scenario.preparation.*;
import com.scholarmba.ai.robot.scenario.provenance.ScenarioProvenanceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static com.scholarmba.ai.robot.scenario.preparation.PreparationContracts.*;

/** Persisted audits only: no current eligibility, generation, certification, or publication side effects. */
@Service
public class ScenarioPreparationAuditService {
    private final ScenarioProvenanceService provenance;
    private final ScenarioPreparationRepository audits;
    private final RobotScenarioPersistenceRepository scenarios;
    private final PreviewCodec codec;
    public ScenarioPreparationAuditService(ScenarioProvenanceService provenance, ScenarioPreparationRepository audits,
            RobotScenarioPersistenceRepository scenarios, PreviewCodec codec) {
        this.provenance = provenance; this.audits = audits; this.scenarios = scenarios; this.codec = codec;
    }
    // Existing repositories use FOR SHARE; all statements are SELECT, not a PG read-only transaction.
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Receipt read(UUID project, UUID scenario, UUID version) {
        var origin = provenance.read(project, scenario, version); // Identity, PROJECT_ACCESS, scope and evidence integrity.
        if (origin.kind() != ScenarioProvenanceService.Kind.DETERMINISTIC)
            throw new PreviewException(409, "DETERMINISTIC_PROVENANCE_REQUIRED");
        try {
            var validations = new ArrayList<BusinessValidation>();
            for (var row : audits.validations(project, version)) {
                var v = row.validation();
                ScenarioBusinessValidationService.verifyIntegrity(row, codec);
                if (!project.equals(v.projectId()) || !scenario.equals(v.scenarioId()) || !version.equals(v.versionId())
                        || v.id() == null || v.actor() == null || v.actor().id() == null || v.actor().origin() == null
                        || !hash(v.contentHash()) || v.validatedAt() == null || v.idempotencyKey() == null
                        || v.idempotencyKey().isBlank() || !v.idempotencyKey().equals(v.idempotencyKey().trim()) || v.idempotencyKey().length() > 128
                        || !codec.hash(new ValidationCommand(project, scenario, version, v.actor(), v.contentHash())).equals(v.requestHash()))
                    throw invalid("BUSINESS_VALIDATION_INTEGRITY_INVALID");
                if (validations.stream().anyMatch(previous -> previous.id().equals(v.id()))) throw invalid("BUSINESS_VALIDATION_INTEGRITY_INVALID");
                validations.add(v);
            }
            // UUID's Java signed ordering differs from PostgreSQL's UUID ordering; use its canonical string.
            validations.sort(Comparator.comparing(BusinessValidation::validatedAt).thenComparing(v -> v.id().toString()));
            var row = audits.preparation(project, version);
            SourcePreparation preparation = null;
            if (row.isPresent()) {
                var p = row.orElseThrow().preparation();
                if (!codec.hash(p).equals(row.orElseThrow().integrityHash()) || !project.equals(p.projectId())
                        || !scenario.equals(p.scenarioId()) || !version.equals(p.versionId()) || p.validationId() == null
                        || p.actor() == null || p.actor().id() == null || p.actor().origin() == null || !hash(p.contentHash())
                        || !hash(p.sourceSha256()) || !hash(p.certificationHash()) || p.sourceBytes() <= 0
                        || p.generatorVersion() == null || p.generatorVersion().isBlank() || p.preparedAt() == null
                        || !codec.hash(new PreparationCommand(project, scenario, version, p.validationId(), p.actor(), p.contentHash())).equals(p.requestHash()))
                    throw invalid("SOURCE_PREPARATION_INTEGRITY_INVALID");
                var approval = validations.stream().filter(v -> v.id().equals(p.validationId())).findFirst()
                        .orElseThrow(() -> invalid("SOURCE_PREPARATION_INTEGRITY_INVALID"));
                if (!approval.contentHash().equals(p.contentHash())) throw invalid("SOURCE_PREPARATION_INTEGRITY_INVALID");
                var stored = scenarios.findVersionById(project, version).orElseThrow(() -> invalid("SCENARIO_SOURCE_INTEGRITY_INVALID"));
                if (!scenario.equals(stored.scenarioId()) || !project.equals(stored.projectId()) || !version.equals(stored.id())
                        || stored.robotSource() == null || !p.sourceSha256().equals(stored.robotSourceSha256()))
                    throw invalid("SCENARIO_SOURCE_INTEGRITY_INVALID");
                var bytes = stored.robotSource().getBytes(StandardCharsets.UTF_8);
                if (bytes.length != p.sourceBytes() || !ScenarioSourcePreparationService.sha256(bytes).equals(p.sourceSha256()))
                    throw invalid("SCENARIO_SOURCE_INTEGRITY_INVALID");
                preparation = p;
            }
            return new Receipt(project, scenario, version, List.copyOf(validations), preparation);
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw invalid("SCENARIO_PREPARATION_INTEGRITY_INVALID");
        }
    }
    private static boolean hash(String value) { return value != null && value.matches("[0-9a-f]{64}"); }
    private static PreviewException invalid(String code) { return new PreviewException(409, code); }
    private record ValidationCommand(UUID projectId, UUID scenarioId, UUID versionId, ActorIdentity actor, String contentHash) { }
    private record PreparationCommand(UUID projectId, UUID scenarioId, UUID versionId, UUID validationId, ActorIdentity actor, String contentHash) { }
    public record Receipt(UUID projectId, UUID scenarioId, UUID versionId, List<BusinessValidation> businessValidations,
            @JsonInclude(JsonInclude.Include.ALWAYS) SourcePreparation sourcePreparation) { }
}
