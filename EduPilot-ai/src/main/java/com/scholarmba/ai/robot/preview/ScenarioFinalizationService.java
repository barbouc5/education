package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission;
import com.scholarmba.ai.robot.catalog.project.*;
import com.scholarmba.ai.robot.model.*;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.scenario.preparation.DeterministicScenarioVerifier;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import com.scholarmba.ai.robot.specification.TestSpecificationAnalysisService;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Same scenario/version, editable working content; never a publication approval. */
@Service
public class ScenarioFinalizationService {
    private final DeterministicScenarioVerifier verifier;
    private final PreviewValidationService validation;
    private final RobotScenarioPersistenceRepository scenarios;
    private final JdbcTemplate jdbc;
    private final PreviewCodec json;
    private final HumanCatalogPreviewService humanPreviews;
    private final RobotPlanPreviewRepository previews;
    private final TestSpecificationAnalysisService analysis;
    private final TransactionTemplate tx;

    public ScenarioFinalizationService(DeterministicScenarioVerifier verifier, PreviewValidationService validation,
            RobotScenarioPersistenceRepository scenarios, JdbcTemplate jdbc, PreviewCodec json,
            HumanCatalogPreviewService humanPreviews, RobotPlanPreviewRepository previews,
            TestSpecificationAnalysisService analysis, PlatformTransactionManager transactions) {
        this.verifier=verifier; this.validation=validation; this.scenarios=scenarios; this.jdbc=jdbc; this.json=json;
        this.humanPreviews=humanPreviews; this.previews=previews;
        this.analysis=analysis; this.tx=new TransactionTemplate(transactions);
    }
    public DraftScenarioCreationService.DraftReceipt create(UUID project, Create command) {
        return tx.execute(t->{
            var actor=verifier.authorize(project,Permission.CREATE_DRAFT);
            validation.lock(project);
            if(command==null || command.id()==null) throw error(400,"FINALIZATION_REQUEST_INVALID");
            // Client-generated UUID is an idempotency key, never an authorization identity.
            var catalog=validation.designCatalog(project);
            var prior=scenarios.findScenario(project,command.id());
            if(prior.isPresent()) {
                var versions=scenarios.listVersions(project,command.id());
                var v=versions.stream().filter(x->x.versionNumber()==1).findFirst().orElseThrow();
                var history=jdbc.queryForList("SELECT actor_id::text || ':' || actor_origin FROM edupilot_test.test_robot_finalization_history WHERE version_id=? AND revision=1",String.class,v.id());
                var first=jdbc.queryForList("SELECT document::text FROM edupilot_test.test_robot_finalization_history WHERE version_id=? AND revision=1",String.class,v.id());
                var requested=validateTechnicalBindings(initial(command,catalog),catalog);
                if(history.isEmpty() || !(actor.id()+":"+actor.origin().name()).equals(history.get(0)) || first.isEmpty()
                        || !json.decode(first.get(0),Document.class).equals(requested)) throw error(409,"FINALIZATION_CREATE_CONFLICT");
                return receipt(v);
            }
            var document=initial(command,catalog); check(document);
            document=validateTechnicalBindings(document,catalog);
            var scenario=scenarios.createScenario(command.id(),project,document.name(),null);
            var v=scenarios.createNextVersion(UUID.randomUUID(),scenario.id(),project,document.description(),
                    json.encode(new RobotPlan("1.0",document.name(),List.of())),null,null,catalog.configurationVersion());
            persist(project,v.id(),0,document,actor,"CREATED");
            return receipt(v);
        });
    }
    private static Document initial(Create c,ProjectRobotCatalogSnapshot catalog) {
        if(c.steps()!=null && c.steps().stream().anyMatch(Objects::isNull)) throw error(422,"FINALIZATION_STEP_INVALID");
        return new Document(c.name(),c.description(), c.steps()==null ? List.of() : c.steps().stream()
                .map(s->new Step(s.id(),s.description(),catalog.keywords().stream().filter(k->k.name().equals(s.keywordName())).map(ProjectRobotKeyword::id).findFirst().orElse(null),s.arguments(),"IMPORTED_PROPOSAL","UNRESOLVED",false)).toList());
    }
    public View read(UUID project,UUID scenario,UUID version) {
        return tx.execute(t->{verifier.authorize(project,Permission.PROJECT_ACCESS);verifier.lock(project,scenario,version);
            return view(project,scenario,version);});
    }
    public View save(UUID project,UUID scenario,UUID version,Save command) {
        return tx.execute(t->{var actor=edit(project,scenario,version);var old=view(project,scenario,version);
            if(command==null) throw error(400,"FINALIZATION_REQUEST_INVALID");
            expected(old,command.revision(),command.editToken()); check(command.document());
            var document=normalize(command.document(),old.document());
            document=validateTechnicalBindings(document,old.catalog());
            persist(project,version,old.revision(),document,actor,"SAVED");
            // Work is untrusted until explicitly compiled. Retain consumed previews and old audits.
            jdbc.update("UPDATE edupilot_test.test_robot_scenario_version SET robot_source=NULL,robot_source_sha256=NULL,business_description=?,robot_plan=CAST(? AS jsonb) WHERE id=? AND project_id=?",
                    document.description(),json.encode(new RobotPlan("1.0",document.name(),List.of())),version,project);
            return view(project,scenario,version);
        });
    }
    public Proposal propose(UUID project,UUID scenario,UUID version,ProposalRequest command) {
        // No transaction/row lock while Ollama is running. Recheck revision and catalogue after the response.
        var base=tx.execute(t->{edit(project,scenario,version);var v=view(project,scenario,version);
            if(command==null || command.mode()==null || !Set.of("ALL","MISSING").contains(command.mode())) throw error(400,"FINALIZATION_REQUEST_INVALID");
            expected(v,command.revision(),command.editToken());return v;});
        var targets=base.document().steps().stream().filter(s->!"MANUAL".equals(s.origin())
                && (s.keywordId()==null || !"VALIDATED".equals(s.state()))).toList();
        if("MISSING".equals(command.mode()) && targets.isEmpty()) throw error(422,"NO_UNRESOLVED_STEPS");
        String request=base.document().description();
        if("MISSING".equals(command.mode())) {
            var locked=base.document().steps().stream().filter(s->"MANUAL".equals(s.origin()) || "VALIDATED".equals(s.state())).map(s->{
                var keyword=base.catalog().keywords().stream().filter(k->k.id().equals(s.keywordId())).map(ProjectRobotKeyword::name).findFirst().orElse("Association conservée");
                return s.description()+" ["+keyword+" : "+String.join(", ",s.arguments())+"]";
            }).toList();
            request="Contexte informatif, ne pas en extraire d'étapes : "+base.document().description()
                    +"\nAssociations déjà validées, à conserver sans les reproduire : "+String.join(" ; ",locked)
                    +"\nAnalyser UNIQUEMENT les étapes suivantes, exactement une par intention et dans cet ordre : "
                    +String.join(" ; ",targets.stream().map(Step::description).toList());
        }
        if(request.length()>4000) throw error(422,"FINALIZATION_AI_CONTEXT_TOO_LONG");
        var evidence=analysis.analyzeWithEvidence(project,request);
        var proposed=new ArrayList<Step>();
        var specification=evidence.response().specification();
        if(specification!=null && specification.steps()!=null) for(var s:specification.steps()) {
            var k=base.catalog().keywords().stream().filter(x->x.name().equals(s.keywordCandidate())).findFirst().orElse(null);
            proposed.add(new Step(UUID.randomUUID(),s.action()+(s.assertion()==null?"":" — "+s.assertion()),k==null?null:k.id(),s.data(),"AI","UNRESOLVED",false));
        }
        if(proposed.size()>25) throw error(422,"FINALIZATION_AI_TOO_MANY_STEPS");
        if ("MISSING".equals(command.mode()) && proposed.size()!=targets.size())
            throw error(422,"AI_STEP_CORRESPONDENCE_UNRESOLVED");
        var candidate=merge(base.document(),proposed,command.mode());
        return tx.execute(t->{edit(project,scenario,version);var current=view(project,scenario,version);expected(current,base.revision(),base.editToken());
            if(!json.hash(current.catalog()).equals(json.hash(base.catalog()))) throw error(409,"PREVIEW_CATALOG_CHANGED");
            var id=UUID.randomUUID();
            jdbc.update("INSERT INTO edupilot_test.test_robot_finalization_proposal(id,version_id,project_id,revision,edit_token,document) VALUES (?,?,?,?,?,CAST(? AS jsonb))",
                    id,version,project,base.revision(),base.editToken(),json.encode(candidate));
            return new Proposal(id,base.revision(),candidate,evidence.response().mappingStatus(),evidence.response().clarificationQuestions());
        });
    }
    public View accept(UUID project,UUID scenario,UUID version,Accept command) {
        return tx.execute(t->{var actor=edit(project,scenario,version);var old=view(project,scenario,version);
            if(command==null || command.proposalId()==null) throw error(400,"FINALIZATION_REQUEST_INVALID");
            expected(old,command.revision(),command.editToken());
            var candidates=jdbc.query("SELECT document::text FROM edupilot_test.test_robot_finalization_proposal WHERE id=? AND version_id=? AND project_id=? AND revision=? AND edit_token=?",
                    (r,n)->json.decode(r.getString(1),Document.class),command.proposalId(),version,project,old.revision(),command.editToken());
            if(candidates.isEmpty()) throw error(409,"FINALIZATION_PROPOSAL_STALE");
            var document=candidates.get(0);check(document);document=validateTechnicalBindings(document,old.catalog());
            persist(project,version,old.revision(),document,actor,"AI_ACCEPTED");
            jdbc.update("UPDATE edupilot_test.test_robot_scenario_version SET robot_source=NULL,robot_source_sha256=NULL,business_description=?,robot_plan=CAST(? AS jsonb) WHERE id=? AND project_id=?",
                    document.description(),json.encode(new RobotPlan("1.0",document.name(),List.of())),version,project);
            return view(project,scenario,version);
        });
    }
    /** A repeated creation preview is a proposal on the same DRAFT, never an implicit overwrite. */
    public Proposal importPreview(UUID project,UUID scenario,UUID version,ImportPreview command) {
        return tx.execute(t->{edit(project,scenario,version);var old=view(project,scenario,version);
            if(command==null) throw error(400,"FINALIZATION_REQUEST_INVALID");
            expected(old,command.revision(),command.editToken());
            var imported=initial(new Create(scenario,old.document().name(),command.description(),command.steps()),old.catalog());
            check(imported);checkBindings(imported,old.catalog(),false);
            var merged=merge(old.document(),imported.steps(),"ALL");
            var protectedSteps=merged.steps().stream().map(step->{
                var stepId=step.id();
                var prior=old.document().steps().stream().filter(x->x.id().equals(stepId)).findFirst().orElse(null);
                if(prior!=null && ("MANUAL".equals(prior.origin()) || "REVALIDATION_REQUIRED".equals(prior.state()))) step=prior;
                if(!old.document().description().equals(imported.description()))
                    step=new Step(step.id(),step.description(),step.keywordId(),step.arguments(),step.origin(),"VALIDATED".equals(step.state())?"REVALIDATION_REQUIRED":step.state(),false);
                return step;
            }).toList();
            var candidate=new Document(old.document().name(),imported.description(),protectedSteps);
            var id=UUID.randomUUID();
            jdbc.update("INSERT INTO edupilot_test.test_robot_finalization_proposal(id,version_id,project_id,revision,edit_token,document) VALUES (?,?,?,?,?,CAST(? AS jsonb))",
                    id,version,project,old.revision(),old.editToken(),json.encode(candidate));
            return new Proposal(id,old.revision(),candidate,"IMPORTED_PREVIEW",List.of());
        });
    }
    public View compile(UUID project,UUID scenario,UUID version,Compile command) {
        return tx.execute(t->{var actor=edit(project,scenario,version);var work=view(project,scenario,version);
            if(command==null) throw error(400,"FINALIZATION_REQUEST_INVALID");expected(work,command.revision(),command.editToken());
            if(work.revision()==0) throw error(409,"FINALIZATION_SAVE_REQUIRED");
            var catalog=validation.catalog(project); // Real physical V4 gate; no fabricated eligibility.
            if(work.compiled()) {
                try {verifier.verifyForBusiness(project,scenario,version);return work;}
                catch(PreviewException e) {
                    if(!Set.of("DETERMINISTIC_PREVIEW_CERTIFICATION_CHANGED", "DETERMINISTIC_PROVENANCE_REQUIRED").contains(e.code())) throw e;
                    // Rebuild only after the full current V4 assembly. Missing evidence gets a fresh proof;
                    // invalid signatures and all other provenance failures remain fatal.
                }
            }
            var plan=checkBindings(work.document(),catalog,true);
            var issued=humanPreviews.issue(project,plan,work.document().description());
            var evidence=issued.evidence();String payload=issued.payload(),mac=issued.mac();
            jdbc.update("""
                    INSERT INTO edupilot_test.test_robot_scenario_provenance(version_id,project_id,preview_id,actor_id,actor_origin,evidence,integrity_hash)
                    VALUES (?,?,?,?,?,CAST(? AS jsonb),?) ON CONFLICT(version_id) DO UPDATE SET
                    preview_id=EXCLUDED.preview_id,actor_id=EXCLUDED.actor_id,actor_origin=EXCLUDED.actor_origin,evidence=EXCLUDED.evidence,integrity_hash=EXCLUDED.integrity_hash
                    """,version,project,evidence.id(),actor.id(),actor.origin().name(),payload,mac);
            previews.consume(project,evidence.id(),json.hash(work.document()),scenario,version);
            jdbc.update("UPDATE edupilot_test.test_robot_scenario_version SET robot_plan=CAST(? AS jsonb),business_description=?,catalog_configuration_version=?,robot_source=NULL,robot_source_sha256=NULL WHERE id=? AND project_id=?",
                    json.encode(plan),work.document().description(),catalog.configurationVersion(),version,project);
            jdbc.update("UPDATE edupilot_test.test_robot_finalization_work SET compiled_revision=revision,catalog_hash=? WHERE version_id=? AND project_id=?",json.hash(validation.designCatalog(project)),version,project);
            return view(project,scenario,version);
        });
    }
    private ActorIdentity edit(UUID project,UUID scenario,UUID version) {
        var actor=verifier.authorize(project,Permission.CREATE_DRAFT);verifier.lock(project,scenario,version);
        var v=scoped(project,scenario,version);scenarios.requireActiveScenario(project,scenario);
        if(v.publicationStatus()!=RobotScenarioVersionPublicationStatus.DRAFT) throw error(409,"SCENARIO_VERSION_NOT_DRAFT");
        if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM edupilot_test.test_robot_publication_operation WHERE version_id=?)",Boolean.class,version)))
            throw error(409,"SCENARIO_PUBLICATION_RESERVED");
        return actor;
    }
    private StoredRobotScenarioVersion scoped(UUID p,UUID s,UUID v) {
        var version=scenarios.findVersionById(p,v).orElseThrow(()->error(404,"SCENARIO_VERSION_NOT_FOUND"));
        if(!s.equals(version.scenarioId())) throw error(404,"SCENARIO_VERSION_NOT_FOUND");return version;
    }
    private View view(UUID p,UUID s,UUID v) {
        var version=scoped(p,s,v);var catalog=validation.designCatalog(p);
        var rows=jdbc.query("SELECT revision,document::text,compiled_revision,catalog_hash FROM edupilot_test.test_robot_finalization_work WHERE project_id=? AND version_id=?",
                (r,n)->{
                    long revision=r.getLong(1);var document=json.decode(r.getString(2),Document.class);
                    boolean unchanged=json.hash(catalog).equals(r.getString(4));
                    if(!unchanged) document=new Document(document.name(),document.description(),document.steps().stream()
                        .map(x->new Step(x.id(),x.description(),x.keywordId(),x.arguments(),x.origin(),"VALIDATED".equals(x.state())?"REVALIDATION_REQUIRED":x.state(),x.businessConfirmed())).toList());
                    String editToken=token(revision,catalog);
                    var pending=jdbc.query("SELECT id,document::text FROM edupilot_test.test_robot_finalization_proposal WHERE version_id=? AND project_id=? AND revision=? AND edit_token=? ORDER BY created_at DESC,id DESC LIMIT 1",
                            (row,index)->new Proposal(row.getObject(1,UUID.class),revision,json.decode(row.getString(2),Document.class),"SAVED_PROPOSAL",List.of()),v,p,revision,editToken);
                    return new View(p,s,v,revision,document,catalog,unchanged && Objects.equals(r.getObject(3,Long.class),revision),editToken,pending.stream().findFirst().orElse(null));
                },p,v);
        if(!rows.isEmpty()) return rows.get(0);
        var plan=json.decode(version.robotPlanJson(),RobotPlan.class);var steps=new ArrayList<Step>();
        for(var step:plan.steps()) {
            var keyword=catalog.keywords().stream().filter(k->k.name().equals(step.keyword())).findFirst().orElse(null);
            // Stable IDs for a not-yet-saved document.
            var id=UUID.nameUUIDFromBytes((v+":"+steps.size()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            steps.add(new Step(id,step.keyword(),keyword==null?null:keyword.id(),step.arguments(),"EXISTING","UNRESOLVED",false));
        }
        return new View(p,s,v,0,new Document(plan.name(),version.businessDescription(),steps),catalog,false,token(0,catalog),null);
    }
    private void persist(UUID p,UUID v,long revision,Document document,ActorIdentity actor,String operation) {
        jdbc.update("INSERT INTO edupilot_test.test_robot_finalization_work(version_id,project_id,revision,document,catalog_hash) VALUES (?,?,?,CAST(? AS jsonb),?) ON CONFLICT(version_id) DO UPDATE SET revision=EXCLUDED.revision,document=EXCLUDED.document,compiled_revision=NULL,catalog_hash=EXCLUDED.catalog_hash,updated_at=CURRENT_TIMESTAMP",
                v,p,revision+1,json.encode(document),json.hash(validation.designCatalog(p)));
        jdbc.update("""
                INSERT INTO edupilot_test.test_robot_finalization_history
                (id,version_id,project_id,revision,actor_id,actor_origin,document,operation,previous_preview_id,previous_integrity_hash)
                VALUES (?,?,?,?,?,?,CAST(? AS jsonb),?,
                    (SELECT preview_id FROM edupilot_test.test_robot_scenario_provenance WHERE version_id=? AND project_id=?),
                    (SELECT integrity_hash FROM edupilot_test.test_robot_scenario_provenance WHERE version_id=? AND project_id=?))
                """,UUID.randomUUID(),v,p,revision+1,actor.id(),actor.origin().name(),json.encode(document),operation,v,p,v,p);

    }
    static Document normalize(Document requested,Document old) {
        var steps=new ArrayList<Step>();
        for(var s:requested.steps()) {
            var prior=old.steps().stream().filter(x->x.id().equals(s.id())).findFirst().orElse(null);
            boolean stepDescriptionUnchanged=prior!=null && prior.description().equals(s.description());
            boolean bindingUnchanged=prior!=null && Objects.equals(prior.keywordId(),s.keywordId()) && prior.arguments().equals(s.arguments());
            boolean unchanged=stepDescriptionUnchanged && bindingUnchanged;
            String state=s.state();
            boolean meaningUnchanged=prior!=null && stepDescriptionUnchanged && old.description().equals(requested.description());
            if(prior!=null && !bindingUnchanged) state="UNRESOLVED";
            else if(prior!=null && !meaningUnchanged && "VALIDATED".equals(prior.state())) state="REVALIDATION_REQUIRED";
            // Missing legacy fields decode false. Changed text is cleared by the editor; an explicit new true is retained.
            boolean businessConfirmed=s.businessConfirmed();
            steps.add(new Step(s.id(),s.description(),s.keywordId(),s.arguments(),unchanged?prior.origin():"MANUAL",state,businessConfirmed));
        }
        return new Document(requested.name(),requested.description(),steps);
    }
    static Document merge(Document base,List<Step> proposals,String mode) {
        var result=new ArrayList<Step>();int target=0;
        for(int index=0;index<base.steps().size();index++) {
            var step=base.steps().get(index);
            if("VALIDATED".equals(step.state()) || "MANUAL".equals(step.origin())) {result.add(step);continue;}
            int proposalIndex="ALL".equals(mode)?index:target++;
            if(proposalIndex<proposals.size()) {
                var p=proposals.get(proposalIndex);
                result.add(new Step(step.id(),step.description(),p.keywordId(),p.arguments(),"AI","UNRESOLVED",step.businessConfirmed()));
            } else result.add(step);
        }
        // Targeted assistance may never insert extra instructions outside the unresolved slots.
        if("ALL".equals(mode)) for(int index=base.steps().size();index<proposals.size();index++) result.add(proposals.get(index));
        return new Document(base.name(),base.description(),result);
    }
    static void check(Document d) {
        if(d==null || d.name()==null || d.name().isBlank() || d.name().length()>120 || d.description()==null
                || d.description().trim().length()<10 || d.description().length()>4000 || d.steps()==null || d.steps().size()>25)
            throw error(422,"FINALIZATION_DOCUMENT_INVALID");
        var ids=new HashSet<UUID>();
        for(var s:d.steps()) if(s==null || s.id()==null || !ids.add(s.id()) || s.description()==null || s.description().isBlank()
                || s.description().length()>1000 || s.arguments()==null || s.arguments().size()>25
                || s.arguments().stream().anyMatch(a->a==null || a.length()>200) || s.state()==null
                || !Set.of("UNRESOLVED","VALIDATED","REVALIDATION_REQUIRED").contains(s.state())) throw error(422,"FINALIZATION_STEP_INVALID");
    }
    static RobotPlan checkBindings(Document d,ProjectRobotCatalogSnapshot catalog,boolean complete) {
        var steps=new ArrayList<RobotStep>();
        for(int i=0;i<d.steps().size();i++) {
            var s=d.steps().get(i);
            if(s.keywordId()==null) {if(complete || "VALIDATED".equals(s.state())) throw error(422,"STEP_"+(i+1)+"_UNRESOLVED");continue;}
            var k=catalog.keywords().stream().filter(x->x.id().equals(s.keywordId())).findFirst().orElseThrow(()->error(422,"FINALIZATION_KEYWORD_NOT_AUTHORIZED"));
            if(complete || "VALIDATED".equals(s.state())) {
                try {new RobotPlanValidator().validate(new RobotPlan("1.0",d.name(),List.of(new RobotStep(k.name(),s.arguments()))),catalog);}
                catch(com.scholarmba.ai.robot.exception.InvalidRobotPlanException e) {throw error(422,"STEP_"+(i+1)+"_ARGUMENTS_INVALID");}
            }
            if(complete && !"VALIDATED".equals(s.state())) throw error(422,"STEP_"+(i+1)+"_VALIDATION_REQUIRED");
            if(complete && !s.businessConfirmed()) throw error(422,"STEP_"+(i+1)+"_BUSINESS_CONFIRMATION_REQUIRED");
            steps.add(new RobotStep(k.name(),s.arguments()));
        }
        var plan=new RobotPlan("1.0",d.name(),steps);if(complete) new RobotPlanValidator().validate(plan,catalog);return plan;
    }
    /** Technical VALIDATED is server-produced only: every bound keyword and argument signature is checked here. */
    static Document validateTechnicalBindings(Document document,ProjectRobotCatalogSnapshot catalog) {
        var validator=new RobotPlanValidator();
        var steps=document.steps().stream().map(step->{
            if(step.keywordId()==null)
                return new Step(step.id(),step.description(),null,step.arguments(),step.origin(),"UNRESOLVED",step.businessConfirmed());
            var keyword=catalog.keywords().stream().filter(candidate->candidate.id().equals(step.keywordId()))
                    .findFirst().orElseThrow(()->error(422,"FINALIZATION_KEYWORD_NOT_AUTHORIZED"));
            String state="UNRESOLVED";
            try {
                validator.validate(new RobotPlan("1.0",document.name(),List.of(new RobotStep(keyword.name(),step.arguments()))),catalog);
                state="VALIDATED";
            } catch(com.scholarmba.ai.robot.exception.InvalidRobotPlanException ignored) {
                // Keep the user's selection and arguments in the DRAFT; only compilation is blocked.
            }
            return new Step(step.id(),step.description(),step.keywordId(),step.arguments(),step.origin(),state,step.businessConfirmed());
        }).toList();
        return new Document(document.name(),document.description(),steps);
    }
    private String token(long revision,ProjectRobotCatalogSnapshot catalog) { return json.hash(List.of(revision,json.hash(catalog))); }
    private static void expected(View v,long revision,String token) {if(v.revision()!=revision || !v.editToken().equals(token)) throw error(409,"FINALIZATION_REVISION_STALE");}
    private static DraftScenarioCreationService.DraftReceipt receipt(StoredRobotScenarioVersion v) {return new DraftScenarioCreationService.DraftReceipt(v.scenarioId(),v.id(),v.versionNumber(),"DRAFT");}
    private static PreviewException error(int status,String code) {return new PreviewException(status,code);}
    public record Document(String name,String description,List<Step> steps) { }
    /**
     * state tracks technical binding review: VALIDATED means the backend verified the keyword/arguments
     * against the current project catalog; UNRESOLVED or REVALIDATION_REQUIRED cannot compile.
     * businessConfirmed independently records the BA's confirmation that the step text matches the intent.
     */
    public record Step(UUID id,String description,UUID keywordId,List<String> arguments,String origin,String state,boolean businessConfirmed) {
        /** Source compatibility for existing code and old documents; absent confirmation is always false. */
        public Step(UUID id,String description,UUID keywordId,List<String> arguments,String origin,String state) {
            this(id,description,keywordId,arguments,origin,state,false);
        }
    }
    public record View(UUID projectId,UUID scenarioId,UUID versionId,long revision,Document document,ProjectRobotCatalogSnapshot catalog,boolean compiled,String editToken,Proposal pendingProposal) { }
    public record Proposal(UUID id,long revision,Document document,String mappingStatus,List<String> questions) { }
    public record Create(UUID id,String name,String description,List<Seed> steps) { @JsonAnySetter public void reject(String k,Object v){throw error(400,"CLIENT_FIELD_FORBIDDEN");} }
    public record Seed(UUID id,String description,String keywordName,List<String> arguments) { }
    public record Save(long revision,String editToken,Document document) { @JsonAnySetter public void reject(String k,Object v){throw error(400,"CLIENT_FIELD_FORBIDDEN");} }
    public record ProposalRequest(long revision,String editToken,String mode) { }
    public record ImportPreview(long revision,String editToken,String description,List<Seed> steps) { @JsonAnySetter public void reject(String k,Object v){throw error(400,"CLIENT_FIELD_FORBIDDEN");} }
    public record Accept(long revision,String editToken,UUID proposalId) { }
    public record Compile(long revision,String editToken) { }
}
