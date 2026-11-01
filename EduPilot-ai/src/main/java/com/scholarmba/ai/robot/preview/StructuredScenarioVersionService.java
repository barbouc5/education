package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.scenario.preparation.*;
import com.scholarmba.ai.robot.scenario.provenance.ScenarioProvenanceService;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import com.scholarmba.ai.robot.specification.RobotCapabilityRegistry;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Structured human edits are reassembled and signed anew; ancestry is never an approval. */
@Service
public class StructuredScenarioVersionService {
    private final DeterministicScenarioVerifier verifier;
    private final ScenarioProvenanceService origins;
    private final RobotScenarioPersistenceRepository scenarios;
    private final ScenarioPreparationRepository preparations;
    private final DeterministicVersionLineageRepository lineage;
    private final PreviewValidationService validation;
    private final DeterministicPreviewService previews;
    private final DeterministicDraftVersionCreationService versions;
    private final RobotPlanPreviewRepository previewStore;
    private final DeterministicPreviewProofVerifier proofs;
    private final DeterministicPreviewSemanticValidator semantics;
    private final RobotCapabilityRegistry registry;
    private final RobotPlanValidator validator;
    private final PreviewCodec codec;
    private final JdbcTemplate jdbc;
    private HumanCatalogPreviewService humanPreviews;
    @org.springframework.beans.factory.annotation.Autowired
    public void setHumanPreviews(HumanCatalogPreviewService service) { this.humanPreviews=service; }

    public StructuredScenarioVersionService(DeterministicScenarioVerifier verifier, ScenarioProvenanceService origins,
            RobotScenarioPersistenceRepository scenarios, ScenarioPreparationRepository preparations,
            DeterministicVersionLineageRepository lineage, PreviewValidationService validation,
            DeterministicPreviewService previews, DeterministicDraftVersionCreationService versions,
            RobotPlanPreviewRepository previewStore, DeterministicPreviewProofVerifier proofs,
            DeterministicPreviewSemanticValidator semantics, RobotCapabilityRegistry registry,
            RobotPlanValidator validator, PreviewCodec codec, JdbcTemplate jdbc) {
        this.verifier=verifier; this.origins=origins; this.scenarios=scenarios; this.preparations=preparations;
        this.lineage=lineage; this.validation=validation; this.previews=previews; this.versions=versions;
        this.previewStore=previewStore; this.proofs=proofs; this.semantics=semantics; this.registry=registry;
        this.validator=validator; this.codec=codec; this.jdbc=jdbc;
    }

    @Transactional
    public EditView read(UUID project, UUID scenario, UUID version) {
        verifier.authorize(project, Permission.PROJECT_ACCESS);
        verifier.lock(project, scenario, version);
        origins.read(project, scenario, version); // Archive integrity; no certification renewal or side effects.
        return view(project, scenario, version);
    }

    @Transactional
    public DraftScenarioCreationService.DraftReceipt derive(UUID project, UUID scenario, UUID source, Command command) {
        var actor=verifier.authorize(project, Permission.CREATE_DRAFT);
        check(command, false);
        verifier.lock(project, scenario, source);
        String requestHash=codec.hash(new Request("DERIVED_STRUCTURED", project, scenario, source, command));
        var replay=replay(project, actor, command.idempotencyKey(), requestHash);
        if (replay.isPresent()) return receipt(scoped(project, scenario, replay.get()));
        // A published source is verified against its own persisted proof, never rewritten.
        var verified=verifier.verifyPublished(project, scenario, source);
        var base=view(project, scenario, source);
        requireToken(base, command.editToken());
        UUID previewId;
        if(verified.deterministicEvidence()!=null && verified.deterministicEvidence().schemaVersion()==3) {
            if(humanPreviews==null) throw error(409,"HUMAN_CATALOG_PREVIEW_UNAVAILABLE");
            var issued=humanPreviews.issue(project,base.plan(),base.businessDescription());
            if(!base.plan().equals(issued.evidence().assembly().plan())) throw error(409,"STRUCTURED_PLAN_CHANGED");
            previewId=issued.evidence().id();
        } else {
            var preview=previews.create(project,request(base.plan(),base.businessDescription()));
            if(!base.plan().equals(preview.assembly().plan())) throw error(409,"STRUCTURED_PLAN_CHANGED");
            previewId=preview.previewId();
        }
        var result=versions.create(project, scenario, new DeterministicVersionDraftRequest(
                previewId, source, base.businessDescription()));
        audit(project, scenario, result.versionId(), source, actor, command, requestHash, previewId, "DERIVED_STRUCTURED");
        return result;
    }

    @Transactional
    public EditView save(UUID project, UUID scenario, UUID version, Command command) {
        var actor=verifier.authorize(project, Permission.CREATE_DRAFT);
        check(command, true);
        verifier.lock(project, scenario, version);
        String requestHash=codec.hash(new Request("STRUCTURED_EDIT", project, scenario, version, command));
        var replay=replay(project, actor, command.idempotencyKey(), requestHash);
        if (replay.isPresent()) {
            if (!version.equals(replay.get())) throw error(409, "STRUCTURED_EDIT_IDEMPOTENCY_CONFLICT");
            return view(project, scenario, version);
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM edupilot_test.test_robot_finalization_work WHERE version_id=? AND project_id=?)",Boolean.class,version,project)))
            throw error(409,"FINALIZATION_EDITOR_REQUIRED");
        verifier.verifyForBusiness(project, scenario, version); // Checks DRAFT, active scenario and old proof.
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM edupilot_test.test_robot_publication_operation WHERE version_id=?)", Boolean.class, version)))
            throw error(409, "SCENARIO_PUBLICATION_RESERVED");
        var before=view(project, scenario, version);
        requireToken(before, command.editToken());
        sameStructure(before.plan(), command.plan());
        var catalog=validation.catalog(project); // Physical V4 admission is mandatory for structured editing.
        validator.validate(command.plan(), catalog);
        var preview=previews.create(project, request(command.plan(), before.businessDescription()));
        var stored=previewStore.lock(project, preview.previewId()).orElseThrow(() -> error(409,"PREVIEW_NOT_FOUND"));
        var evidence=proofs.verify(stored, project, actor, Instant.now());
        var assembled=semantics.validate(evidence, project, validation.catalog(project));
        if (!command.plan().equals(assembled.assembly().plan())) throw error(409, "STRUCTURED_PLAN_CHANGED");
        if (!evidence.expiresAt().isAfter(Instant.now())) throw error(410, "PREVIEW_EXPIRED");
        if (jdbc.update("""
                UPDATE edupilot_test.test_robot_scenario_version
                SET robot_plan=CAST(? AS jsonb), robot_source=NULL, robot_source_sha256=NULL, catalog_configuration_version=?
                WHERE id=? AND project_id=? AND scenario_id=? AND publication_status='DRAFT'
                """, codec.encode(command.plan()), catalog.configurationVersion(), version, project, scenario)!=1)
            throw error(409,"SCENARIO_VERSION_NOT_DRAFT");
        if (jdbc.update("""
                UPDATE edupilot_test.test_robot_scenario_provenance
                SET preview_id=?, actor_id=?, actor_origin=?, evidence=CAST(? AS jsonb), integrity_hash=?
                WHERE version_id=? AND project_id=?
                """, evidence.id(), actor.id(), actor.origin().name(), stored.evidence(), stored.integrityHash(), version, project)!=1)
            throw error(409,"DETERMINISTIC_PROVENANCE_REQUIRED");
        previewStore.consume(project, evidence.id(), requestHash, scenario, version);
        audit(project, scenario, version, version, actor, command, requestHash, evidence.id(), "STRUCTURED_EDIT");
        return view(project, scenario, version);
    }

    private EditView view(UUID project, UUID scenario, UUID version) {
        var v=scoped(project, scenario, version);
        var proof=preparations.provenance(project, version);
        String token=codec.hash(new Revision(v.id(), v.robotPlanJson(), v.businessDescription(),
                v.catalogConfigurationVersion(), proof.map(PreparationContracts.Provenance::integrityHash).orElse(null)));
        UUID source=lineage.find(project, scenario, version).map(DeterministicVersionLineageRepository.Lineage::baseVersionId).orElse(null);
        String operation=jdbc.query("SELECT operation FROM edupilot_test.test_robot_structured_edit WHERE project_id=? AND version_id=? ORDER BY created_at DESC, id DESC LIMIT 1",
                (rs,n)->rs.getString(1),project,version).stream().findFirst().orElse("ORIGINAL");
        return new EditView(project,scenario,version,v.versionNumber(),v.publicationStatus().name(),
                codec.decode(v.robotPlanJson(),RobotPlan.class),v.businessDescription(),token,source,operation);
    }
    private StoredRobotScenarioVersion scoped(UUID project, UUID scenario, UUID version) {
        var v=scenarios.findVersionById(project,version).orElseThrow(()->error(404,"SCENARIO_VERSION_NOT_FOUND"));
        if (!scenario.equals(v.scenarioId()) || !project.equals(v.projectId())) throw error(404,"SCENARIO_VERSION_NOT_FOUND");
        return v;
    }
    private DeterministicPreviewRequest request(RobotPlan plan, String description) {
        var steps=new ArrayList<DeterministicPreviewRequest.Step>();
        for (var step:plan.steps()) {
            var binding=registry.supportedBindings().stream().filter(b->b.keywordName().equals(step.keyword()))
                    .findFirst().orElseThrow(()->error(422,"STRUCTURED_KEYWORD_UNSUPPORTED"));
            if (step.arguments()==null || step.arguments().size()!=binding.arguments().size()) throw error(422,"STRUCTURED_ARGUMENT_COUNT_INVALID");
            var parameters=new LinkedHashMap<String,String>();
            for (int i=0;i<binding.arguments().size();i++) parameters.put(binding.arguments().get(i).inputName(),step.arguments().get(i));
            steps.add(new DeterministicPreviewRequest.Step(binding.type(), parameters));
        }
        return new DeterministicPreviewRequest(plan.name(), description, steps);
    }
    static void sameStructure(RobotPlan original, RobotPlan edited) {
        if (edited==null || !"1.0".equals(edited.schemaVersion()) || edited.steps()==null || original.steps().size()!=edited.steps().size())
            throw error(422,"STRUCTURED_STEPS_IMMUTABLE");
        for(int i=0;i<original.steps().size();i++) {
            var a=original.steps().get(i); var b=edited.steps().get(i);
            if (b==null || !a.keyword().equals(b.keyword()) || b.arguments()==null || a.arguments().size()!=b.arguments().size())
                throw error(422,"STRUCTURED_STEPS_IMMUTABLE");
        }
    }
    private Optional<UUID> replay(UUID project, ActorIdentity actor, String key, String hash) {
        return jdbc.query("SELECT version_id,request_hash FROM edupilot_test.test_robot_structured_edit WHERE project_id=? AND actor_id=? AND actor_origin=? AND idempotency_key=?",
                (rs,n)-> { if(!hash.equals(rs.getString("request_hash"))) throw error(409,"STRUCTURED_EDIT_IDEMPOTENCY_CONFLICT");
                    return rs.getObject("version_id",UUID.class); },project,actor.id(),actor.origin().name(),key).stream().findFirst();
    }
    private void audit(UUID project, UUID scenario, UUID version, UUID source, ActorIdentity actor, Command c,
            String hash, UUID preview, String operation) {
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_structured_edit
                (id,project_id,scenario_id,version_id,source_version_id,operation,actor_id,actor_origin,idempotency_key,request_hash,previous_content_hash,preview_id)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """, UUID.randomUUID(),project,scenario,version,source,operation,actor.id(),actor.origin().name(),c.idempotencyKey(),hash,c.editToken(),preview);
    }
    private static void check(Command c, boolean save) {
        if(c==null || c.editToken()==null || !c.editToken().matches("[0-9a-f]{64}") || c.idempotencyKey()==null
                || !c.idempotencyKey().matches("[A-Za-z0-9_-]{1,128}") || (save ? c.plan()==null : c.plan()!=null))
            throw error(400,"INVALID_STRUCTURED_EDIT_REQUEST");
    }
    private static void requireToken(EditView v,String token) {
        if(!v.editToken().equals(token)) throw error(409,"SCENARIO_EDIT_STALE");
    }
    private static DraftScenarioCreationService.DraftReceipt receipt(StoredRobotScenarioVersion v) {
        return new DraftScenarioCreationService.DraftReceipt(v.scenarioId(),v.id(),v.versionNumber(),v.publicationStatus().name());
    }
    private static PreviewException error(int status,String code) { return new PreviewException(status,code); }
    public record Command(String editToken,String idempotencyKey,RobotPlan plan) {
        @JsonAnySetter public void reject(String key,Object value) { throw error(400,"CLIENT_FIELD_FORBIDDEN"); }
    }
    public record EditView(UUID projectId,UUID scenarioId,UUID versionId,int versionNumber,String status,RobotPlan plan,
            String businessDescription,String editToken,UUID sourceVersionId,String origin) { }
    private record Revision(UUID versionId,String plan,String description,long catalogVersion,String proofHash) { }
    private record Request(String operation,UUID projectId,UUID scenarioId,UUID versionId,Command command) { }
}
