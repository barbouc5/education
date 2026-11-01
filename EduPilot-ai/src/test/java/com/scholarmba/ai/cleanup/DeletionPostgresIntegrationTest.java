package com.scholarmba.ai.cleanup;

import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.preview.*;
import com.scholarmba.ai.robot.specification.*;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import com.scholarmba.ai.robot.scenario.persistence.RobotScenarioPersistenceRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import java.util.concurrent.*;
import static com.scholarmba.ai.cleanup.DeletionService.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Requires an explicitly selected scratch server. Never connects to application data. */
@EnabledIfSystemProperty(named="edupilot.deletion.scratch-port", matches="55479")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DeletionPostgresIntegrationTest {
    JdbcTemplate db; TransactionTemplate tx; DeletionService service; ProjectAccessGuard guard;
    static final UUID RESOURCE = UUID.fromString("00000000-0000-0000-0000-000000002001");
    static final String HASH = "a".repeat(64);
    @BeforeAll void migrate() {
        String host = "jdbc:postgresql://127.0.0.1:"+System.getProperty("edupilot.deletion.scratch-port")+"/";
        var admin = new JdbcTemplate(new DriverManagerDataSource(host+"postgres", "deletion_test", ""));
        String database="edupilot_deletion_test_"+UUID.randomUUID().toString().replace("-", "");
        admin.execute("CREATE DATABASE "+database); // generated scratch name, never reuse an existing database
        var source = new DriverManagerDataSource(host+database, "deletion_test", "");
        db = new JdbcTemplate(source); tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .locations("classpath:db/test-platform").target("15").load().migrate();
        UUID project=project(), scenario=scenario(project), version=version(project,scenario,7);
        String before=db.queryForObject("SELECT to_jsonb(v)::text FROM edupilot_test.test_robot_scenario_version v WHERE id=?",String.class,version);
        Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .locations("classpath:db/test-platform").load().migrate();
        assertThat(db.queryForObject("SELECT last_version_number FROM edupilot_test.test_robot_scenario WHERE id=?",Integer.class,scenario)).isEqualTo(7);
        assertThat(db.queryForObject("SELECT to_jsonb(v)::text FROM edupilot_test.test_robot_scenario_version v WHERE id=?",String.class,version)).isEqualTo(before);
        guard=mock(ProjectAccessGuard.class); service=new DeletionService(db,guard);
    }
    UUID project() { UUID id=UUID.randomUUID(); db.update("INSERT INTO edupilot_test.test_project(id,technical_key,name,application_type) VALUES (?,?,?,'WEB')",id,"p-"+id,"Projet "+id); return id; }
    UUID scenario(UUID p) { UUID id=UUID.randomUUID(); db.update("INSERT INTO edupilot_test.test_robot_scenario(id,project_id,business_name) VALUES (?,?,'Brouillon')",id,p); return id; }
    UUID version(UUID p, UUID s, int n) { UUID id=UUID.randomUUID(); db.update("INSERT INTO edupilot_test.test_robot_scenario_version(id,scenario_id,project_id,version_number,business_description,robot_plan,catalog_configuration_version) VALUES (?,?,?,?,'Test','{}',1)",id,s,p,n); return id; }
    UUID keyword(UUID p) { UUID id=UUID.randomUUID(); db.update("INSERT INTO edupilot_test.test_project_robot_resource(project_id,resource_id,import_order) VALUES (?,?,0)",p,RESOURCE); db.update("INSERT INTO edupilot_test.test_robot_keyword(id,project_id,resource_id,name,normalized_name,display_order) VALUES (?,?,?,'Mon mot cle','monmotcle',0)",id,p,RESOURCE);return id; }
    UUID argument(UUID k,int pos) {UUID id=UUID.randomUUID();db.update("INSERT INTO edupilot_test.test_robot_keyword_argument(id,keyword_id,position,name,type,max_length) VALUES (?,?,?,?,'TEXT',50)",id,k,pos,"arg"+pos);return id;}
    Options options(Key k) {return tx.execute(status->service.options(k));}
    void remove(Key k) {var o=options(k); tx.executeWithoutResult(status->service.delete(k,new Confirmation(o.name(),o.token())));}
    long count(String table,UUID id) {return db.queryForObject("SELECT count(*) FROM edupilot_test."+table+" WHERE id=?",Long.class,id);}
    @Test void emptyProjectAndUnusedEnvironmentAreDeletedWithoutTouchingOtherProject() {
        UUID p=project(),other=project(); db.update("INSERT INTO edupilot_test.test_environment(id,project_id,code,name,browser_base_url,runner_base_url) VALUES (?,?,'DEV','Dev','https://browser','https://target')",UUID.randomUUID(),p);
        remove(new Key(p,Target.PROJECT,null,null)); assertThat(count("test_project",p)).isZero(); assertThat(count("test_project",other)).isOne();
    }
    @Test void projectWithScenarioIsBlocked() {UUID p=project();scenario(p);var k=new Key(p,Target.PROJECT,null,null); assertThat(options(k).allowed()).isFalse();assertThatThrownBy(()->remove(k)).isInstanceOf(DeletionBlockedException.class);assertThat(count("test_project",p)).isOne();}
    @Test void expiredPreviewStillBlocksProject() {UUID p=project();preview(p);assertThat(options(new Key(p,Target.PROJECT,null,null)).allowed()).isFalse();}
    UUID preview(UUID p) {UUID id=UUID.randomUUID();db.update("INSERT INTO edupilot_test.test_robot_plan_preview(id,project_id,actor_id,actor_origin,expires_at,evidence,integrity_hash) VALUES (?,?,?,'SIMULATED',CURRENT_TIMESTAMP-INTERVAL '1 day','{}',?)",id,p,UUID.randomUUID(),HASH);return id;}
    @Test void scenarioWithBareDraftsIsDeleted() {UUID p=project(),s=scenario(p),v=version(p,s,1); remove(new Key(p,Target.SCENARIO,null,s));assertThat(count("test_robot_scenario",s)).isZero();assertThat(count("test_robot_scenario_version",v)).isZero();}
    @Test void publishedVersionAndItsScenarioAreBlocked() {UUID p=project(),s=scenario(p),v=version(p,s,1);db.update("UPDATE edupilot_test.test_robot_scenario_version SET robot_source='source',robot_source_sha256=?,publication_status='PUBLISHED',published_suite_reference='fixture.robot',published_at=CURRENT_TIMESTAMP WHERE id=?",HASH,v);assertThat(options(new Key(p,Target.SCENARIO,null,s)).allowed()).isFalse();assertThatThrownBy(()->remove(new Key(p,Target.VERSION,s,v))).isInstanceOf(DeletionBlockedException.class);}
    UUID consumed(UUID p, UUID s, UUID v) {
        UUID preview=preview(p);
        db.update("UPDATE edupilot_test.test_robot_plan_preview SET scenario_id=?,version_id=?,request_hash=?,consumed_at=CURRENT_TIMESTAMP WHERE id=?",s,v,HASH,preview);
        db.update("INSERT INTO edupilot_test.test_robot_scenario_provenance(version_id,project_id,preview_id,actor_id,actor_origin,evidence,integrity_hash) VALUES (?,?,?,?,'SIMULATED','{}',?)",v,p,preview,UUID.randomUUID(),HASH);
        return preview;
    }
    @Test void deterministicDraftCleanupAndFreshRecreationAreScoped() {
        UUID p=project(),s=scenario(p),v=version(p,s,1),preview=consumed(p,s,v);
        UUID other=scenario(p),otherV=version(p,other,1),otherPreview=consumed(p,other,otherV);
        remove(new Key(p,Target.SCENARIO,null,s));
        assertThat(count("test_robot_scenario",s)).isZero();
        assertThat(count("test_robot_scenario_version",v)).isZero();
        assertThat(count("test_robot_plan_preview",preview)).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario_provenance WHERE version_id=?",Long.class,v)).isZero();
        assertThat(count("test_robot_plan_preview",otherPreview)).isOne();
        UUID fresh=scenario(p),freshV=version(p,fresh,1),freshPreview=consumed(p,fresh,freshV);
        assertThat(freshPreview).isNotEqualTo(preview);
        remove(new Key(p,Target.VERSION,fresh,freshV));
        assertThat(count("test_robot_scenario",fresh)).isOne();
        assertThat(count("test_robot_plan_preview",freshPreview)).isZero();
    }
    @Test void draftCleanupRollsBackWhenUnexpectedReferencePreventsVersionDelete() {
        UUID p=project(),s=scenario(p),v=version(p,s,1),preview=consumed(p,s,v);
        db.execute("CREATE TABLE edupilot_test.draft_cleanup_hold(version_id UUID REFERENCES edupilot_test.test_robot_scenario_version(id))");
        try {
            db.update("INSERT INTO edupilot_test.draft_cleanup_hold VALUES (?)",v);
            assertThatThrownBy(()->remove(new Key(p,Target.SCENARIO,null,s))).isInstanceOf(DataAccessException.class);
            assertThat(count("test_robot_plan_preview",preview)).isOne();
            assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario_provenance WHERE version_id=?",Long.class,v)).isOne();
            assertThat(count("test_robot_scenario",s)).isOne();
        } finally {db.execute("DROP TABLE edupilot_test.draft_cleanup_hold");}
    }

    @Test void lineageProtectsBaseAndChildEvenDrafts() {UUID p=project(),s=scenario(p),base=version(p,s,1),v=version(p,s,2); db.update("INSERT INTO edupilot_test.test_robot_scenario_version_lineage(version_id,project_id,scenario_id,base_version_id,request_hash) VALUES (?,?,?,?,?)",v,p,s,base,HASH);assertThat(options(new Key(p,Target.VERSION,s,base)).allowed()).isFalse();assertThat(options(new Key(p,Target.VERSION,s,v)).allowed()).isFalse();}
    @Test void deletingHighestDraftNeverReusesItsNumber() {UUID p=project(),s=scenario(p),v=version(p,s,5);remove(new Key(p,Target.VERSION,s,v));var repo=new RobotScenarioPersistenceRepository(db);var next=tx.execute(status->repo.createNextVersion(UUID.randomUUID(),s,p,"Next","{}",null,null,1));assertThat(next.versionNumber()).isEqualTo(6);}
    @Test void wrongProjectOrScenarioCannotDeleteVersion() {UUID p=project(),other=project(),s=scenario(p),v=version(p,s,1),otherS=scenario(p);assertThatThrownBy(()->remove(new Key(other,Target.VERSION,s,v))).isInstanceOf(PreviewException.class);assertThatThrownBy(()->remove(new Key(p,Target.VERSION,otherS,v))).isInstanceOf(PreviewException.class);assertThat(count("test_robot_scenario_version",v)).isOne();}
    @Test void unusedKeywordDeletesOnlyItsOwnArgumentsAndKeepsGlobalResource() {UUID p=project(),k=keyword(p),a=argument(k,0);db.update("INSERT INTO edupilot_test.test_robot_argument_allowed_value(argument_id,value,display_order) VALUES (?,'value',0)",a);remove(new Key(p,Target.KEYWORD,null,k));assertThat(count("test_robot_keyword_argument",a)).isZero();assertThat(count("robot_resource",RESOURCE)).isOne();}
    @Test void keywordWithScenarioReferencesIsBlocked() {UUID p=project(),k=keyword(p);scenario(p);assertThatThrownBy(()->remove(new Key(p,Target.KEYWORD,null,k))).isInstanceOf(DeletionBlockedException.class);}
    @Test void onlyTerminalArgumentIsDisposable() {UUID p=project(),k=keyword(p),a=argument(k,0),b=argument(k,1);assertThat(options(new Key(p,Target.ARGUMENT,k,a)).allowed()).isFalse();remove(new Key(p,Target.ARGUMENT,k,b));assertThat(count("test_robot_keyword_argument",a)).isOne();assertThat(count("test_robot_keyword_argument",b)).isZero();}
    @Test void protectedProfileBlocksKeywordAndConfiguration() {UUID p=project(),k=keyword(p);profile(p,true);assertThat(options(new Key(p,Target.KEYWORD,null,k)).allowed()).isFalse();assertThat(options(new Key(p,Target.CATALOG,null,null)).allowed()).isFalse();}
    void profile(UUID p,boolean validated) {db.update("INSERT INTO edupilot_test.test_project_robot_profile(project_id,catalog_version,validated_configuration_version,validated_at) VALUES (?,'1.0',?,?)",p,validated?1L:null,validated?java.sql.Timestamp.from(java.time.Instant.now()):null);}
    @Test void localUnprotectedConfigurationCanBeRemovedWithoutDeletingGlobalResource() {UUID p=project(),k=keyword(p);profile(p,false);remove(new Key(p,Target.CATALOG,null,null));assertThat(count("test_robot_keyword",k)).isZero();assertThat(count("robot_resource",RESOURCE)).isOne();assertThat(db.queryForObject("SELECT configuration_version FROM edupilot_test.test_project WHERE id=?",Long.class,p)).isEqualTo(2);}
    @Test void exactNameIsRequired() {UUID p=project();var k=new Key(p,Target.PROJECT,null,null);var o=options(k);assertThatThrownBy(()->tx.executeWithoutResult(status->service.delete(k,new Confirmation("wrong",o.token())))).isInstanceOf(PreviewException.class);assertThat(count("test_project",p)).isOne();}
    @Test void changedTargetRequiresNewConfirmation() {UUID p=project();var k=new Key(p,Target.PROJECT,null,null);var o=options(k);db.update("UPDATE edupilot_test.test_project SET name='Renamed' WHERE id=?",p);assertThatThrownBy(()->tx.executeWithoutResult(status->service.delete(k,new Confirmation(o.name(),o.token())))).isInstanceOf(PreviewException.class);}
    @Test void missingConfirmationIsRejected() {UUID p=project();assertThatThrownBy(()->tx.executeWithoutResult(status->service.delete(new Key(p,Target.PROJECT,null,null),null))).isInstanceOf(PreviewException.class);}
    @Test void foreignKeyFailureRollsBackEveryCleanupStep() {UUID p=project(),k=keyword(p);profile(p,false);db.execute("CREATE TABLE edupilot_test.deletion_test_hold(project_id UUID REFERENCES edupilot_test.test_project(id))");try {db.update("INSERT INTO edupilot_test.deletion_test_hold VALUES (?)",p);assertThatThrownBy(()->remove(new Key(p,Target.PROJECT,null,null))).isInstanceOf(DataAccessException.class);assertThat(count("test_robot_keyword",k)).isOne();assertThat(count("test_project",p)).isOne();} finally {db.execute("DROP TABLE edupilot_test.deletion_test_hold");}}
    @Test void parallelDeletesHaveExactlyOneWinner() throws Exception {UUID p=project();var k=new Key(p,Target.PROJECT,null,null);var o=options(k);var barrier=new CyclicBarrier(2);try(var pool=Executors.newFixedThreadPool(2)){Callable<Boolean> run=()->{barrier.await();try {tx.executeWithoutResult(status->service.delete(k,new Confirmation(o.name(),o.token())));return true;}catch(PreviewException e){return false;}};var a=pool.submit(run);var b=pool.submit(run);assertThat(List.of(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);}}
    @Test void parallelVersionAllocationsAfterDeletionHaveDistinctIncreasingNumbers() throws Exception {UUID p=project(),s=scenario(p),v=version(p,s,8);remove(new Key(p,Target.VERSION,s,v));var barrier=new CyclicBarrier(2);try(var pool=Executors.newFixedThreadPool(2)){Callable<Integer> run=()->{barrier.await();return tx.execute(status->new RobotScenarioPersistenceRepository(db).createNextVersion(UUID.randomUUID(),s,p,"Next","{}",null,null,1).versionNumber());};var a=pool.submit(run);var b=pool.submit(run);assertThat(List.of(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder(9,10);}}
    @Test void projectPermissionIsRequiredBeforeAnySql() {UUID p=project();doThrow(new PreviewException(403,"PROJECT_PERMISSION_DENIED")).when(guard).requireAccess(p);assertThatThrownBy(()->remove(new Key(p,Target.PROJECT,null,null))).isInstanceOf(PreviewException.class);assertThat(count("test_project",p)).isOne();}

    @Test void physicalCertificationSurvivesDraftDeletionAndStillProtectsCatalog() {
        UUID p=project(),k=keyword(p),s=scenario(p),v=version(p,s,1);
        db.update("INSERT INTO edupilot_test.test_project_robot_resource_certification(id,project_id,configuration_version,manifest_hash,runner_id,verifier_version,image_digest,key_id,verified_at,expires_at,nonce,attestation_hash,signature,report) VALUES (?,?,1,?,'fixture','test','digest','key',CURRENT_TIMESTAMP-INTERVAL '2 day',CURRENT_TIMESTAMP-INTERVAL '1 day',?,?, 'fixture','{}')",UUID.randomUUID(),p,HASH,UUID.randomUUID().toString(),UUID.randomUUID().toString().replace("-", "").repeat(2));
        assertThat(options(new Key(p,Target.PROJECT,null,null)).allowed()).isFalse();
        assertThat(options(new Key(p,Target.KEYWORD,null,k)).allowed()).isFalse();
        remove(new Key(p,Target.VERSION,s,v));
        assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test.test_project_robot_resource_certification WHERE project_id=?",Long.class,p)).isOne();
    }
    @Test void executionAndReportAreNeverRemovedEvenForDraft() {
        UUID p=project(),s=scenario(p),v=version(p,s,1),env=UUID.randomUUID(),execution=UUID.randomUUID(),report=UUID.randomUUID();
        db.update("INSERT INTO edupilot_test.test_environment(id,project_id,code,name,browser_base_url,runner_base_url) VALUES (?,?,'DEV','Dev','https://browser','https://target')",env,p);
        db.update("INSERT INTO edupilot_test.test_robot_execution(id,scenario_version_id,project_id,environment_id,runner_execution_id,status,queued_at) VALUES (?,?,?,?,?,'QUEUED',CURRENT_TIMESTAMP)",execution,v,p,env,UUID.randomUUID());
        db.update("INSERT INTO edupilot_test.test_robot_execution_report(id,execution_id,report_type,file_reference,sha256,byte_size) VALUES (?,?,'OUTPUT_XML','fixture.xml',?,1)",report,execution,HASH);
        assertThatThrownBy(()->remove(new Key(p,Target.SCENARIO,null,s))).isInstanceOf(DeletionBlockedException.class);
        assertThat(count("test_robot_execution",execution)).isOne();assertThat(count("test_robot_execution_report",report)).isOne();
    }
    @Test void immutableBusinessValidationIsPreserved() {
        UUID p=project(),s=scenario(p),v=version(p,s,1),preview=preview(p),audit=UUID.randomUUID();
        db.update("INSERT INTO edupilot_test.test_robot_scenario_provenance(version_id,project_id,preview_id,actor_id,actor_origin,evidence,integrity_hash) VALUES (?,?,?,?,'SIMULATED','{}',?)",v,p,preview,UUID.randomUUID(),HASH);
        db.update("INSERT INTO edupilot_test.test_robot_business_validation(id,project_id,scenario_id,version_id,content_hash,actor_id,actor_origin,idempotency_key,request_hash,validated_at,integrity_hash) VALUES (?,?,?,?,?,?,'SIMULATED','fixture',?,CURRENT_TIMESTAMP,?)",audit,p,s,v,HASH,UUID.randomUUID(),HASH,HASH);
        UUID sibling=version(p,s,2);
        assertThat(options(new Key(p,Target.VERSION,s,sibling)).blockers()).anyMatch(reason -> reason.contains("historique"));
        assertThat(options(new Key(p,Target.SCENARIO,null,s)).archivable()).isTrue();
        String before=db.queryForObject("SELECT to_jsonb(a)::text FROM edupilot_test.test_robot_business_validation a WHERE id=?",String.class,audit);
        assertThatThrownBy(()->remove(new Key(p,Target.SCENARIO,null,s))).isInstanceOf(DeletionBlockedException.class);
        assertThat(db.queryForObject("SELECT to_jsonb(a)::text FROM edupilot_test.test_robot_business_validation a WHERE id=?",String.class,audit)).isEqualTo(before);
    }
    @Test void concurrentNewVersionInvalidatesScenarioDeletionConfirmation() throws Exception {
        UUID p=project(),s=scenario(p);version(p,s,1);var key=new Key(p,Target.SCENARIO,null,s);var o=options(key);
        var locked=new CountDownLatch(1);var finish=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var writer=pool.submit(()->tx.execute(status->{db.queryForList("SELECT id FROM edupilot_test.test_robot_scenario WHERE id=? FOR UPDATE",s);version(p,s,2);locked.countDown();try {finish.await(5,TimeUnit.SECONDS);}catch(InterruptedException e){throw new RuntimeException(e);}return true;}));
            assertThat(locked.await(5,TimeUnit.SECONDS)).isTrue();
            var deletion=pool.submit(()->{try {tx.executeWithoutResult(status->service.delete(key,new Confirmation(o.name(),o.token())));return "deleted";}catch(PreviewException e){return e.code();}});
            finish.countDown();assertThat(writer.get(10,TimeUnit.SECONDS)).isTrue();assertThat(deletion.get(10,TimeUnit.SECONDS)).isEqualTo("DELETION_CONFLICT");
        }
        assertThat(count("test_robot_scenario",s)).isOne();
    }
    @Test void versionAllocationRollbackPreservesHighWaterMark() {
        UUID p=project(),s=scenario(p);version(p,s,3);
        assertThatThrownBy(()->tx.executeWithoutResult(status->{new RobotScenarioPersistenceRepository(db).createNextVersion(UUID.randomUUID(),s,p,"Next","{}",null,null,1);throw new IllegalStateException("rollback");})).isInstanceOf(IllegalStateException.class);
        assertThat(db.queryForObject("SELECT last_version_number FROM edupilot_test.test_robot_scenario WHERE id=?",Integer.class,s)).isEqualTo(3);
    }

    @Test void wrongProjectCannotDeleteKeywordOrArgument() {
        UUID p=project(),other=project(),k=keyword(p),a=argument(k,0);
        assertThatThrownBy(()->remove(new Key(other,Target.KEYWORD,null,k))).isInstanceOf(PreviewException.class);
        assertThatThrownBy(()->remove(new Key(other,Target.ARGUMENT,k,a))).isInstanceOf(PreviewException.class);
        assertThat(count("test_robot_keyword",k)).isOne();assertThat(count("test_robot_keyword_argument",a)).isOne();
    }
    @Test void concurrentPublicationPreventsDraftDeletion() throws Exception {
        UUID p=project(),s=scenario(p),v=version(p,s,1);var key=new Key(p,Target.VERSION,s,v);var o=options(key);
        var locked=new CountDownLatch(1);var finish=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var publisher=pool.submit(()->tx.execute(status->{db.update("UPDATE edupilot_test.test_robot_scenario_version SET robot_source='fixture',robot_source_sha256=?,publication_status='PUBLISHED',published_suite_reference='fixture.robot',published_at=CURRENT_TIMESTAMP WHERE id=?",HASH,v);locked.countDown();try {finish.await(5,TimeUnit.SECONDS);}catch(InterruptedException e){throw new RuntimeException(e);}return true;}));
            assertThat(locked.await(5,TimeUnit.SECONDS)).isTrue();
            var deletion=pool.submit(()->{try {tx.executeWithoutResult(status->service.delete(key,new Confirmation(o.name(),o.token())));return "deleted";}catch(PreviewException e){return e.code();}});
            finish.countDown();assertThat(publisher.get(10,TimeUnit.SECONDS)).isTrue();assertThat(deletion.get(10,TimeUnit.SECONDS)).isEqualTo("DELETION_CONFLICT");
        }
        assertThat(count("test_robot_scenario_version",v)).isOne();
    }
    @Test void entireDurablePublicationChainRemainsByteForByteUnchanged() {
        UUID p=project(),s=scenario(p),v=version(p,s,1),preview=preview(p),audit=UUID.randomUUID(),operation=UUID.randomUUID(),actor=UUID.randomUUID();
        tx.executeWithoutResult(status->{
            db.update("UPDATE edupilot_test.test_robot_scenario_version SET robot_source='fixture',robot_source_sha256=? WHERE id=?",HASH,v);
            db.update("UPDATE edupilot_test.test_robot_plan_preview SET scenario_id=?,version_id=?,request_hash=?,consumed_at=CURRENT_TIMESTAMP WHERE id=?",s,v,HASH,preview);
            db.update("INSERT INTO edupilot_test.test_robot_scenario_provenance(version_id,project_id,preview_id,actor_id,actor_origin,evidence,integrity_hash) VALUES (?,?,?,?,'SIMULATED','{}',?)",v,p,preview,actor,HASH);
            db.update("INSERT INTO edupilot_test.test_robot_business_validation(id,project_id,scenario_id,version_id,content_hash,actor_id,actor_origin,idempotency_key,request_hash,validated_at,integrity_hash) VALUES (?,?,?,?,?,?,'SIMULATED','fixture',?,CURRENT_TIMESTAMP,?)",audit,p,s,v,HASH,actor,HASH,HASH);
            db.update("INSERT INTO edupilot_test.test_robot_source_preparation(version_id,project_id,scenario_id,validation_id,content_hash,actor_id,actor_origin,request_hash,source_sha256,source_bytes,generator_version,certification_hash,prepared_at,integrity_hash) VALUES (?,?,?,?,?,?,'SIMULATED',?,?,7,'fixture',?,CURRENT_TIMESTAMP,?)",v,p,s,audit,HASH,actor,HASH,HASH,HASH,HASH);
            db.update("INSERT INTO edupilot_test.test_robot_publication_operation(id,project_id,scenario_id,version_id,reservation,integrity_hash,state) VALUES (?,?,?,?,CAST(? AS jsonb),?,'RESERVED')",operation,p,s,v,"{\"fileName\":\"fixture.robot\",\"sourceSha256\":\""+HASH+"\"}",HASH);
            db.update("UPDATE edupilot_test.test_robot_publication_operation SET state='ARTIFACT_READY' WHERE id=?",operation);
            db.update("UPDATE edupilot_test.test_robot_scenario_version SET publication_status='PUBLISHED',published_suite_reference='fixture.robot',published_at=CURRENT_TIMESTAMP WHERE id=?",v);
            db.update("UPDATE edupilot_test.test_robot_publication_operation SET state='PUBLISHED',published_at=CURRENT_TIMESTAMP WHERE id=?",operation);
        });
        var before=publicationSnapshot(p);
        assertThatThrownBy(()->remove(new Key(p,Target.VERSION,s,v))).isInstanceOf(DeletionBlockedException.class);
        assertThatThrownBy(()->remove(new Key(p,Target.SCENARIO,null,s))).isInstanceOf(DeletionBlockedException.class);
        assertThatThrownBy(()->remove(new Key(p,Target.PROJECT,null,null))).isInstanceOf(DeletionBlockedException.class);
        assertThat(publicationSnapshot(p)).isEqualTo(before);
    }
    List<String> publicationSnapshot(UUID p) {
        return List.of("test_robot_scenario_version","test_robot_plan_preview","test_robot_scenario_provenance","test_robot_business_validation","test_robot_source_preparation","test_robot_publication_operation").stream()
                .map(table->db.queryForObject("SELECT jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text FROM edupilot_test."+table+" t WHERE project_id=?",String.class,p)).toList();
    }

    @Test void projectOptionsExposeOnlyRealScopedDependencyCounts() {
        UUID p=project(),s=scenario(p),v=version(p,s,1),env=UUID.randomUUID(),run=UUID.randomUUID();
        db.update("UPDATE edupilot_test.test_robot_scenario_version SET robot_source='fixture',robot_source_sha256=?,publication_status='PUBLISHED',published_suite_reference='fixture.robot',published_at=CURRENT_TIMESTAMP WHERE id=?",HASH,v);
        db.update("INSERT INTO edupilot_test.test_environment(id,project_id,code,name,browser_base_url,runner_base_url) VALUES (?,?,'DEV','Dev','https://browser','https://target')",env,p);
        db.update("INSERT INTO edupilot_test.test_robot_execution(id,scenario_version_id,project_id,environment_id,runner_execution_id,status,queued_at) VALUES (?,?,?,?,?,'QUEUED',CURRENT_TIMESTAMP)",run,v,p,env,UUID.randomUUID());
        db.update("INSERT INTO edupilot_test.test_robot_execution_report(id,execution_id,report_type,file_reference,sha256,byte_size) VALUES (?,?,'OUTPUT_XML','fixture.xml',?,1)",UUID.randomUUID(),run,HASH);
        UUID other=project();scenario(other);scenario(other);
        var o=options(new Key(p,Target.PROJECT,null,null));
        assertThat(o.allowed()).isFalse();assertThat(o.blockers()).contains("1 scénario associé.","1 version publiée à conserver.","1 exécution à conserver.","1 rapport Robot à conserver.");
        assertThat(options(new Key(other,Target.PROJECT,null,null)).blockers()).contains("2 scénarios associés.").doesNotContain("1 exécution à conserver.");
    }
    @Test void archivedParentRejectsAdmissionsButPreservesReadsAndAdmittedClaims() {
        UUID p=project(),s=scenario(p),v=version(p,s,1),env=UUID.randomUUID();
        db.update("INSERT INTO edupilot_test.test_environment(id,project_id,code,name,browser_base_url,runner_base_url) VALUES (?,?,'DEV','Dev','https://browser','https://runner')",env,p);
        var repo=new RobotScenarioPersistenceRepository(db);
        UUID admitted=UUID.randomUUID();
        tx.executeWithoutResult(status->repo.claimExecution(admitted,v,p,env,"admitted",java.time.Instant.now()));
        tx.executeWithoutResult(status->repo.archiveScenario(p,s));
        assertThatThrownBy(()->tx.executeWithoutResult(status->repo.createNextVersion(UUID.randomUUID(),s,p,"Next","{}",null,null,1))).isInstanceOf(PreviewException.class).hasMessageContaining("SCENARIO_ARCHIVED");
        assertThatThrownBy(()->tx.executeWithoutResult(status->repo.claimExecution(UUID.randomUUID(),v,p,env,"new",java.time.Instant.now()))).isInstanceOf(PreviewException.class);
        assertThatThrownBy(()->tx.executeWithoutResult(status->repo.claimReplayExecution(UUID.randomUUID(),v,p,env,admitted,"replay",java.time.Instant.now()))).isInstanceOf(PreviewException.class);
        assertThatThrownBy(()->tx.executeWithoutResult(status->repo.markPublishedWhileActive(p,v,"fixture.robot",java.time.Instant.now()))).isInstanceOf(PreviewException.class);
        assertThat(repo.findVersionById(p,v)).isPresent();
        assertThat(repo.bindRunnerExecution(p,admitted,UUID.randomUUID())).isPresent();
        assertThat(repo.listExecutions(p,s)).hasSize(1);
    }

    @Test void v19RobotProjectSupportsSimulatedOllamaPreviewDraftGenerationAndCleanup() throws Exception {
        var projectRepo = new com.scholarmba.ai.project.repository.TestProjectRepository(db);
        var projects = new com.scholarmba.ai.project.service.TestProjectService(projectRepo,
                new com.scholarmba.ai.project.repository.TestEnvironmentRepository(db),
                new com.scholarmba.ai.project.service.EnvironmentUrlValidator("web"));
        assertThat(projects.listAvailableTestEngines()).extracting(com.scholarmba.ai.project.dto.TestEngineResponse::code)
                .containsExactly("ROBOT_FRAMEWORK");
        var project = tx.execute(status -> projects.createProject(new com.scholarmba.ai.project.dto.ProjectRequest(
                "ai-v19-" + UUID.randomUUID(), "AI V19", null, "WEB", true, 1L, "ROBOT_FRAMEWORK")));
        UUID p = project.id();
        assertThat(projectRepo.findById(p).orElseThrow().testEngine()).isEqualTo(com.scholarmba.ai.project.model.TestEngine.ROBOT_FRAMEWORK);
        var fixture = com.scholarmba.ai.robot.RobotTestFixtures.catalogSnapshot();
        var catalog = new ProjectRobotCatalogSnapshot(p, 1,
                new com.scholarmba.ai.robot.catalog.project.ProjectRobotProfile(p, "1.0", "Ouvrir le navigateur",
                        "Fermer le navigateur avec diagnostic", true, true), fixture.resources(), fixture.keywords());
        var catalogs = mock(com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService.class);
        when(catalogs.loadRequiredForGeneration(p)).thenReturn(catalog); // Physical V4 boundary is simulated here.
        var json = new ObjectMapper();
        String request = "Ouvrir la page des élèves et vérifier que le titre Gestion des élèves est visible.";
        String response = """
                {"intent":"Vérifier les élèves","preconditions":[],"steps":[
                {"action":"Ouvrir la page des élèves","data":[],"assertion":""},
                {"action":"Vérifier le titre","data":[],"assertion":"Le titre Gestion des élèves est visible"}],
                "testData":[],"assertions":["Le titre Gestion des élèves est visible"],
                "ambiguities":[],"clarificationQuestions":[],"assumptions":[],"missingInformation":[]}
                """;
        var transport = new org.springframework.web.client.RestTemplate();
        var server = org.springframework.test.web.client.MockRestServiceServer.bindTo(transport).build();
        server.expect(org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo("http://mock-ollama.invalid/api/generate"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.method(org.springframework.http.HttpMethod.POST))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.model").value("audit-model"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.format").value("json"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.stream").value(false))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.prompt").value(org.hamcrest.Matchers.containsString(request)))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess(
                        json.writeValueAsString(Map.of("response", response)), org.springframework.http.MediaType.APPLICATION_JSON));
        var ollama = new com.scholarmba.ai.ollama.RestTemplateOllamaClient(transport, "http://mock-ollama.invalid/api/generate", "audit-model", "", json);
        var analysis = new TestSpecificationAnalysisService(ollama, json, catalogs, new TestSpecificationPromptBuilder(json),
                new BusinessUnderstandingPromptBuilder(json), new BusinessUnderstandingValidator(), new BusinessToRobotMappingService(), null, false, 6);
        var evidence = analysis.analyzeWithEvidence(p, request);
        server.verify();
        assertThat(evidence.response().generationAllowed()).isTrue();
        var generated = new com.scholarmba.ai.robot.service.RobotFileGenerator(new com.scholarmba.ai.robot.service.RobotPlanValidator())
                .generate(evidence.response().robotPlanAssembly().plan(), catalog);
        assertThat(generated.robotSource()).contains("*** Test Cases ***", "Aller a la page EduPilot", "/eleves", "Verifier le titre de page");
        var actor = new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.SIMULATED);
        var permissions = mock(ProjectAuthorizationService.class);
        var validation = mock(PreviewValidationService.class);
        when(validation.catalog(p)).thenReturn(catalog);
        var certifications = mock(com.scholarmba.ai.robot.catalog.certification.CertificationRepository.class);
        when(certifications.findLatest(p, 1)).thenReturn(Optional.of(new com.scholarmba.ai.robot.catalog.certification.CertificationRepository.StoredCertification(
                p, 1, HASH, "nonce", "{}", Instant.now(), Instant.now().plusSeconds(900), HASH)));
        var repository = new RobotPlanPreviewRepository(db);
        var codec = new PreviewCodec(json);
        var previewService = new RobotPlanPreviewService(() -> actor, permissions, validation, repository, certifications, codec, java.time.Duration.ofMinutes(10));
        var preview = tx.execute(status -> previewService.store(p, evidence));
        var drafts = new DraftScenarioCreationService(() -> actor, permissions, validation, repository, new RobotScenarioPersistenceRepository(db), codec);
        var draft = tx.execute(status -> drafts.create(p, preview.previewId(), "AI V19", request));
        assertThat(draft.publicationStatus()).isEqualTo("DRAFT");
        var retry = tx.execute(status -> drafts.create(p, preview.previewId(), "AI V19", request));
        assertThat(retry).isEqualTo(draft);
        assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario_provenance WHERE version_id=?", Long.class, draft.versionId())).isOne();
        remove(new Key(p, Target.SCENARIO, null, draft.scenarioId()));
        for (String table : List.of("test_robot_scenario", "test_robot_scenario_version", "test_robot_scenario_provenance", "test_robot_plan_preview", "test_robot_business_validation"))
            assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test." + table + " WHERE project_id=?", Long.class, p)).isZero();
        assertThatThrownBy(() -> tx.execute(status -> drafts.create(p, preview.previewId(), "AI V19", request))).hasMessage("PREVIEW_NOT_FOUND");
        assertThat(projectRepo.findById(p)).isPresent();
    }

    @Test void realIaCreationIsIdempotentUntilDeletionAndOldPreviewCannotRecreate() {
        UUID p=project();
        var actor=new ActorIdentity(UUID.randomUUID(),ActorIdentity.Origin.SIMULATED);
        var codec=new PreviewCodec(new ObjectMapper());
        var previews=new RobotPlanPreviewRepository(db);
        var validation=mock(PreviewValidationService.class);
        var catalog=new ProjectRobotCatalogSnapshot(p,1,null,List.of(),List.of());
        when(validation.catalog(p)).thenReturn(catalog);
        var creation=new DraftScenarioCreationService(()->actor,mock(ProjectAuthorizationService.class),validation,previews,new RobotScenarioPersistenceRepository(db),codec);
        var assembly=new RobotPlanAssemblyResult(RobotPlanAssemblyStatus.ASSEMBLED,new RobotPlan("1.0","Test",List.of()),p,1,"test","test",List.of(),List.of());
        UUID old=null;
        for(int i=0;i<2;i++) {
            UUID preview=UUID.randomUUID();
            Instant now=Instant.now().truncatedTo(ChronoUnit.MICROS);
            var evidence=new PreviewEvidence(1,preview,p,actor,now,now.plusSeconds(600),"Test",null,null,assembly,HASH,HASH);
            previews.insert(evidence,codec.encode(evidence),codec.hash(evidence));
            var receipt=tx.execute(status->creation.create(p,preview,"Test","Description"));
            var retry=tx.execute(status->creation.create(p,preview,"Test","Description"));
            assertThat(retry).isEqualTo(receipt);
            remove(new Key(p,Target.SCENARIO,null,receipt.scenarioId()));
            assertThatThrownBy(()->tx.execute(status->creation.create(p,preview,"Test","Description"))).hasMessage("PREVIEW_NOT_FOUND");
            assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario WHERE project_id=?",Long.class,p)).isZero();
            for(String table:List.of("test_robot_scenario_version","test_robot_scenario_provenance","test_robot_plan_preview","test_robot_business_validation"))
                assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test."+table+" WHERE project_id=?",Long.class,p)).isZero();
            assertThat(preview).isNotEqualTo(old);old=preview;
        }
    }
    @Test void realDeterministicCreationCanBeDeletedAndRecreatedWithNewPreview() {
        UUID p=project();
        var actor=new ActorIdentity(UUID.randomUUID(),ActorIdentity.Origin.SIMULATED);
        var codec=new PreviewCodec(new ObjectMapper());
        var previews=new RobotPlanPreviewRepository(db);
        var deterministic=new DeterministicPreviewRepository(db);
        var validation=mock(PreviewValidationService.class);
        var authorization=mock(RobotPlanPreviewService.class);
        when(authorization.authorize(p)).thenReturn(actor);
        var catalog=new ProjectRobotCatalogSnapshot(p,1,null,List.of(),List.of());
        when(validation.catalog(p)).thenReturn(catalog);
        var proofs=mock(DeterministicPreviewProofVerifier.class);
        var semantic=mock(DeterministicPreviewSemanticValidator.class);
        var assembly=new RobotPlanAssemblyResult(RobotPlanAssemblyStatus.ASSEMBLED,new RobotPlan("1.0","Test",List.of()),p,1,"test","test",List.of(),List.of());
        when(semantic.validate(any(),eq(p),eq(catalog))).thenReturn(new DeterministicPreviewSemanticValidator.ValidatedPlan(null,assembly));
        var creation=new DeterministicDraftScenarioCreationService(authorization,validation,previews,deterministic,new RobotScenarioPersistenceRepository(db),proofs,semantic,codec);
        for(int i=0;i<2;i++) {
            UUID preview=UUID.randomUUID();Instant now=Instant.now().truncatedTo(ChronoUnit.MICROS);
            var evidence=new DeterministicPreviewEvidence(1,preview,p,actor,"DETERMINISTIC",now,now.plusSeconds(600),"Test","Description",List.of(),1,HASH,HASH,HASH,now,now.plusSeconds(600),"test","test","key",null,assembly);
            deterministic.insert(evidence,codec.encode(evidence),HASH);
            when(proofs.verify(any(),eq(p),eq(actor),any())).thenReturn(evidence);
            var request=new DeterministicDraftRequest(preview,"Test","Description");
            var receipt=tx.execute(status->creation.create(p,request));
            var retry=tx.execute(status->creation.create(p,request));
            assertThat(retry).isEqualTo(receipt);
            remove(new Key(p,Target.SCENARIO,null,receipt.scenarioId()));
            assertThatThrownBy(()->tx.execute(status->creation.create(p,request))).hasMessage("PREVIEW_NOT_FOUND");
            assertThat(count("test_robot_plan_preview",preview)).isZero();
        }
    }

    @Test void concurrentArchiveWinsBeforeNewExecutionAdmission() throws Exception {
        UUID p=project(),s=scenario(p),v=version(p,s,1),env=UUID.randomUUID();
        db.update("INSERT INTO edupilot_test.test_environment(id,project_id,code,name,browser_base_url,runner_base_url) VALUES (?,?,'DEV','Dev','https://browser','https://runner')",env,p);
        var locked=new CountDownLatch(1);var finish=new CountDownLatch(1);
        var repo=new RobotScenarioPersistenceRepository(db);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var archive=pool.submit(()->tx.execute(status->{
                repo.requireActiveScenario(p,s);repo.archiveScenario(p,s);locked.countDown();
                try {finish.await(5,TimeUnit.SECONDS);}catch(InterruptedException e){throw new RuntimeException(e);}return true;
            }));
            assertThat(locked.await(5,TimeUnit.SECONDS)).isTrue();
            var execution=pool.submit(()->{try {tx.executeWithoutResult(status->repo.claimExecution(UUID.randomUUID(),v,p,env,"race",Instant.now()));return "admitted";}catch(PreviewException e){return e.code();}});
            finish.countDown();assertThat(archive.get(10,TimeUnit.SECONDS)).isTrue();
            assertThat(execution.get(10,TimeUnit.SECONDS)).isEqualTo("SCENARIO_ARCHIVED");
        }
        assertThat(repo.listExecutions(p,s)).isEmpty();
    }

    @Test void concurrentHistoricalValidationBlocksDeletionOfUnvalidatedSibling() throws Exception {
        UUID p=project(),s=scenario(p),v=version(p,s,1),sibling=version(p,s,2);consumed(p,s,v);
        var key=new Key(p,Target.VERSION,s,sibling);var previous=options(key);
        var locked=new CountDownLatch(1);var finish=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var validation=pool.submit(()->tx.execute(status->{
                db.queryForList("SELECT id FROM edupilot_test.test_project WHERE id=? FOR UPDATE",p);
                db.update("INSERT INTO edupilot_test.test_robot_business_validation(id,project_id,scenario_id,version_id,content_hash,actor_id,actor_origin,idempotency_key,request_hash,validated_at,integrity_hash) VALUES (?,?,?,?,?,?,'SIMULATED','race',?,CURRENT_TIMESTAMP,?)",UUID.randomUUID(),p,s,v,HASH,UUID.randomUUID(),HASH,HASH);
                locked.countDown();try {finish.await(5,TimeUnit.SECONDS);}catch(InterruptedException e){throw new RuntimeException(e);}return true;
            }));
            assertThat(locked.await(5,TimeUnit.SECONDS)).isTrue();
            var deletion=pool.submit(()->{try {tx.executeWithoutResult(status->service.delete(key,new Confirmation(previous.name(),previous.token())));return false;}catch(DeletionBlockedException e){return e.blockers().stream().anyMatch(reason->reason.contains("historique"));}});
            finish.countDown();assertThat(validation.get(10,TimeUnit.SECONDS)).isTrue();assertThat(deletion.get(10,TimeUnit.SECONDS)).isTrue();
        }
        assertThat(count("test_robot_scenario_version",sibling)).isOne();
    }

}
