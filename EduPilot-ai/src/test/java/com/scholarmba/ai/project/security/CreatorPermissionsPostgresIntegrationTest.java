package com.scholarmba.ai.project.security;

import com.scholarmba.ai.cleanup.*;
import com.scholarmba.ai.project.dto.*;
import com.scholarmba.ai.project.repository.*;
import com.scholarmba.ai.project.service.*;
import com.scholarmba.ai.project.security.admin.Test2PermissionAttachment;
import com.scholarmba.ai.robot.scenario.execution.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.*;
import static com.scholarmba.ai.project.security.CreatorProjectPermissionsTest.*;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Explicitly selected scratch PostgreSQL only; each run creates a new database. */
@EnabledIfSystemProperty(named="edupilot.deletion.scratch-port",matches="55479")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CreatorPermissionsPostgresIntegrationTest {
    static final String ALL="PROJECT_ACCESS,CREATE_DRAFT,VALIDATE_SCENARIO,PREPARE_ROBOT_SOURCE,PUBLISH_SCENARIO,EXECUTE_SCENARIO";
    JdbcTemplate db; DataSourceTransactionManager manager; TransactionTemplate tx; ProjectActorPermissionRepository grants;
    @BeforeAll void migrate() {
        String host="jdbc:postgresql://127.0.0.1:55479/";
        var admin=new JdbcTemplate(new DriverManagerDataSource(host+"postgres","deletion_test",""));
        String database="edupilot_permissions_test_"+UUID.randomUUID().toString().replace("-","");
        admin.execute("CREATE DATABASE "+database);
        var source=new DriverManagerDataSource(host+database,"deletion_test","");db=new JdbcTemplate(source);
        manager=new DataSourceTransactionManager(source);tx=new TransactionTemplate(manager);grants=new ProjectActorPermissionRepository(db);
        var migration=Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test").locations("classpath:db/test-platform");
        migration.target("16").load().migrate();
        String before=db.queryForObject("SELECT jsonb_agg(to_jsonb(p)-'test_engine' ORDER BY id)::text FROM edupilot_test.test_project p",String.class);
        Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test").locations("classpath:db/test-platform").load().migrate();
        assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test.test_project_actor_permission",Integer.class)).isZero();
        assertThat(db.queryForObject("SELECT jsonb_agg(to_jsonb(p)-'test_engine' ORDER BY id)::text FROM edupilot_test.test_project p",String.class)).isEqualTo(before);
    }
    LocalDraftSecurity security(String permissions) {return new LocalDraftSecurity(local(permissions),grants);}
    TestProjectService projects(LocalDraftSecurity sec) {
        var service=new TestProjectService(new TestProjectRepository(db),new TestEnvironmentRepository(db),new EnvironmentUrlValidator("web"),new LocalProjectPermissionService(sec,grants));
        var proxy=new ProxyFactory(service);proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(manager,new AnnotationTransactionAttributeSource()));
        return (TestProjectService)proxy.getProxy();
    }
    ProjectRequest request(){return new ProjectRequest("p-"+UUID.randomUUID(),"Projet test",null,"WEB",true,null);}
    long rows(UUID p){return db.queryForObject("SELECT count(*) FROM edupilot_test.test_project_actor_permission WHERE project_id=?",Long.class,p);}
    @Test void unifiedContextDeletesOnlyDedicatedDraftWithoutAdminTokenUsingPersistedGrants() throws Exception {
        var env = local(ALL).withProperty("edupilot.security.local-operations", "DELETE_DRAFT");
        var sec = new LocalDraftSecurity(env, grants);
        var project = projects(sec).createProject(request());
        var draft = UUID.randomUUID(); var untouched = UUID.randomUUID();
        for (var id : List.of(draft, untouched)) db.update(
                "INSERT INTO edupilot_test.test_robot_scenario(id,project_id,business_name) VALUES (?,?,'Security dedicated draft')", id, project.id());
        var version = UUID.randomUUID();
        db.update("INSERT INTO edupilot_test.test_robot_scenario_version(id,scenario_id,project_id,version_number,business_description,robot_plan,catalog_configuration_version) VALUES (?,?,?,1,'Dedicated test','{}',1)",
                version, draft, project.id());
        var deletion = new DeletionService(db, new ProjectAccessGuard(sec, sec));
        var proxy = new ProxyFactory(deletion); proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        var operations = new LocalOperationAuthorization(env, sec);
        var context = new EduPilotSecurityContext(sec, sec, operations, env);
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        var mvc = MockMvcBuilders.standaloneSetup(new DeletionController((DeletionService) proxy.getProxy(), sec), new SecurityContextController(context))
                .setControllerAdvice(new DeletionExceptionHandler())
                .addFilters(new AdminMutationFilter("server-fixture-only", env, operations, context))
                .addInterceptors(new LocalProjectWebSecurity(new LocalProjectPermissionService(sec, grants), json, context).interceptor()).build();
        mvc.perform(get("/api/security/me").param("projectId", project.id().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.actions").value(org.hamcrest.Matchers.hasItem("SCENARIO_DELETE")));
        var result = mvc.perform(get("/api/test-projects/{p}/deletion-eligibility", project.id())
                .param("type", "SCENARIO").param("itemId", draft.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.allowed").value(true)).andReturn();
        var options = json.readTree(result.getResponse().getContentAsString());
        mvc.perform(delete("/api/test-projects/{p}/scenarios/{s}", project.id(), draft).contentType("application/json")
                .content(json.writeValueAsString(Map.of("confirmationName", "Security dedicated draft", "expectedToken", options.get("token").asText()))))
                .andExpect(status().isNoContent());
        assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario WHERE id=?", Integer.class, draft)).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario_version WHERE id=?", Integer.class, version)).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario WHERE id=?", Integer.class, untouched)).isOne();
        assertThat(rows(project.id())).isEqualTo(6);
        // Revocation is read server-side, even if a previous browser context allowed deletion.
        db.update("DELETE FROM edupilot_test.test_project_actor_permission WHERE project_id=? AND permission='CREATE_DRAFT'", project.id());
        mvc.perform(delete("/api/test-projects/{p}/scenarios/{s}", project.id(), untouched).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario WHERE id=?", Integer.class, untouched)).isOne();
    }
    @Test void creationCommitsAllSixPermissionsAndSurvivesNewServiceInstances() {
        var sec=security(ALL);var p=projects(sec).createProject(request());assertThat(rows(p.id())).isEqualTo(6);
        for(int replica=0;replica<2;replica++) {
            var restarted=security(ALL);var svc=projects(restarted);
            for(var permission:ProjectAuthorizationService.Permission.values()) restarted.require(restarted.currentActor(),p.id(),permission);
            assertThat(svc.getProject(p.id()).id()).isEqualTo(p.id());assertThat(svc.listEnvironments(p.id())).isEmpty();
        }
        assertThat(db.queryForList("SELECT DISTINCT grant_source FROM edupilot_test.test_project_actor_permission WHERE project_id=?",String.class,p.id())).containsExactly("PROJECT_CREATION");
    }
    @Test void configurationSubsetIsGrantedWithoutEscalation() {
        var sec=security("PROJECT_ACCESS,CREATE_DRAFT");var p=projects(sec).createProject(request());assertThat(rows(p.id())).isEqualTo(2);
        assertThatThrownBy(()->sec.require(sec.currentActor(),p.id(),PUBLISH_SCENARIO)).hasMessage("PROJECT_PERMISSION_DENIED");
        var broad=security(ALL);assertThatThrownBy(()->broad.require(broad.currentActor(),p.id(),PUBLISH_SCENARIO)).hasMessage("PROJECT_PERMISSION_DENIED");
    }
    @Test void grantFailureRollsBackProjectAndPreviouslyInsertedPermissions() {
        db.execute("CREATE FUNCTION edupilot_test.fail_test_grant() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.permission='PUBLISH_SCENARIO' THEN RAISE EXCEPTION 'isolated grant failure'; END IF; RETURN NEW; END $$");
        db.execute("CREATE TRIGGER fail_test_grant BEFORE INSERT ON edupilot_test.test_project_actor_permission FOR EACH ROW EXECUTE FUNCTION edupilot_test.fail_test_grant()");
        var req=request();long before=db.queryForObject("SELECT count(*) FROM edupilot_test.test_project_actor_permission",Long.class);
        try {
            assertThatThrownBy(()->projects(security(ALL)).createProject(req)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test.test_project WHERE technical_key=?",Long.class,req.technicalKey())).isZero();
            assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test.test_project_actor_permission",Long.class)).isEqualTo(before);
        } finally {db.execute("DROP TRIGGER fail_test_grant ON edupilot_test.test_project_actor_permission");db.execute("DROP FUNCTION edupilot_test.fail_test_grant()");}
    }
    @Test void noAccessPermissionRejectsBeforeInsertion() {
        var req=request();assertThatThrownBy(()->projects(security("CREATE_DRAFT")).createProject(req)).hasMessage("PROJECT_CREATION_ACCESS_NOT_CONFIGURED");
        assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test.test_project WHERE technical_key=?",Long.class,req.technicalKey())).isZero();
    }
    @Test void disabledModeDoesNotCreateOrConsumeGrants() {
        var sec=new LocalDraftSecurity(local(ALL).withProperty(LocalDraftSecurity.CREATOR_GRANTS,"false"),grants);
        var p=projects(sec).createProject(request());assertThat(rows(p.id())).isZero();
        assertThatThrownBy(()->sec.require(sec.currentActor(),p.id(),PROJECT_ACCESS)).hasMessage("PROJECT_PERMISSION_DENIED");
    }
    @Test void identityOriginAndProjectAreStrictlyScopedAndHistoricalRightsRemain() {
        var sec=security(ALL);var p=projects(sec).createProject(request());
        assertThatThrownBy(()->sec.require(new ActorIdentity(UUID.randomUUID(),ActorIdentity.Origin.SIMULATED),p.id(),PROJECT_ACCESS)).hasMessage("PROJECT_PERMISSION_DENIED");
        assertThatThrownBy(()->sec.require(new ActorIdentity(ACTOR,ActorIdentity.Origin.AUTHENTICATED),p.id(),PROJECT_ACCESS)).hasMessage("PROJECT_PERMISSION_DENIED");
        assertThatThrownBy(()->sec.require(sec.currentActor(),UUID.randomUUID(),PROJECT_ACCESS)).hasMessage("PROJECT_PERMISSION_DENIED");
        for(var permission:ProjectAuthorizationService.Permission.values()) sec.require(sec.currentActor(),HISTORICAL,permission);
        var other=projects(new LocalDraftSecurity(local(ALL).withProperty("edupilot.security.local-mock.actor-id",UUID.randomUUID().toString()),grants));
        assertThat(other.listProjects()).extracting(x->x.id()).doesNotContain(p.id());
        assertThatThrownBy(()->other.getProject(p.id())).hasMessage("PROJECT_PERMISSION_DENIED");
    }
    @Test void environmentsAreImmediatelyUsableButCannotBeReadByAnotherActor() {
        var sec=security(ALL);var service=projects(sec);var p=service.createProject(request());
        var env=service.createEnvironment(p.id(),new EnvironmentRequest("DEV","Dev","http://localhost:4200","http://web",true));
        assertThat(service.listEnvironments(p.id())).extracting(x->x.id()).containsExactly(env.id());
        var other=projects(new LocalDraftSecurity(local(ALL).withProperty("edupilot.security.local-mock.actor-id",UUID.randomUUID().toString()),grants));
        assertThatThrownBy(()->other.listEnvironments(p.id())).hasMessage("PROJECT_PERMISSION_DENIED");
    }
    @Test void emptyHistoryIs200WhileUnauthorizedProjectIs403() throws Exception {
        var sec=security(ALL);var p=projects(sec).createProject(request());var executions=mock(VersionedRobotExecutionService.class);
        when(executions.history(eq(p.id()),isNull(),isNull(),isNull(),isNull(),isNull(),isNull(),eq(0),eq(25),eq("queuedAt,desc")))
                .thenReturn(new RobotExecutionHistoryPage(List.of(),0,25,0,"queuedAt,desc"));
        var mvc=MockMvcBuilders.standaloneSetup(new VersionedRobotExecutionController(executions,new ProjectAccessGuard(sec,sec))).setControllerAdvice(new VersionedRobotExecutionExceptionHandler()).build();
        mvc.perform(get("/api/test-projects/{p}/robot-executions",p.id())).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/test-projects/{p}/robot-executions",UUID.randomUUID())).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PROJECT_PERMISSION_DENIED"));
    }
    @Test void projectDeletionCleansOnlyItsGrantsAndProtectedProjectRemainsBlocked() {
        var sec=security(ALL);var svc=projects(sec);var p=svc.createProject(request());var other=svc.createProject(request());
        var deletion=new DeletionService(db,new ProjectAccessGuard(sec,sec));var key=new DeletionService.Key(p.id(),DeletionService.Target.PROJECT,null,null);
        var options=tx.execute(s->deletion.options(key));assertThat(options.allowed()).isTrue();
        tx.executeWithoutResult(s->deletion.delete(key,new DeletionService.Confirmation(options.name(),options.token())));
        assertThat(rows(p.id())).isZero();assertThat(rows(other.id())).isEqualTo(6);
        db.update("INSERT INTO edupilot_test.test_robot_scenario(id,project_id,business_name) VALUES (?,?,'Protected')",UUID.randomUUID(),other.id());
        var blocked=new DeletionService.Key(other.id(),DeletionService.Target.PROJECT,null,null);
        assertThat(tx.execute(s->deletion.options(blocked)).allowed()).isFalse();
        assertThat(rows(other.id())).isEqualTo(6);
    }
    @Test void failedDeletionRollsBackPermissionCleanup() {
        var sec=security(ALL);var p=projects(sec).createProject(request());var deletion=new DeletionService(db,new ProjectAccessGuard(sec,sec));
        var key=new DeletionService.Key(p.id(),DeletionService.Target.PROJECT,null,null);var o=tx.execute(s->deletion.options(key));
        db.execute("CREATE TABLE edupilot_test.permission_test_hold(project_id UUID REFERENCES edupilot_test.test_project(id))");
        try {db.update("INSERT INTO edupilot_test.permission_test_hold VALUES (?)",p.id());
            assertThatThrownBy(()->tx.executeWithoutResult(s->deletion.delete(key,new DeletionService.Confirmation(o.name(),o.token())))).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(rows(p.id())).isEqualTo(6);assertThat(projects(sec).getProject(p.id())).isNotNull();
        } finally {db.execute("DROP TABLE edupilot_test.permission_test_hold");}
    }
    @Test void targetedAttachmentIsDryRunThenExplicitAtomicAndIdempotent() {
        db.update("INSERT INTO edupilot_test.test_project(id,technical_key,name,application_type) VALUES (?,'edupilot-test2','EduPilot Test2','WEB')",Test2PermissionAttachment.PROJECT);
        try {
            var sec=security(ALL);var tool=new Test2PermissionAttachment(db,sec,grants);var unrelated=projects(sec).createProject(request());
            var wrongActor=new LocalDraftSecurity(local(ALL).withProperty("edupilot.security.local-mock.actor-id",UUID.randomUUID().toString()),grants);
            var rejectedTool=new Test2PermissionAttachment(db,wrongActor,grants);
            assertThatThrownBy(()->tx.execute(s->rejectedTool.run(false,null,null,"operator-test","Check identity"))).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(()->tx.execute(s->tool.run(false,null,null," ","Check operator"))).isInstanceOf(IllegalArgumentException.class);
            var report=tx.execute(s->tool.run(false,null,null,"operator-test","Approved isolated fixture"));
            assertThat(rows(Test2PermissionAttachment.PROJECT)).isZero();assertThat(report.permissions()).hasSize(6);
            assertThatThrownBy(()->tx.execute(s->tool.run(true,"wrong",report.token(),"operator-test","Approved isolated fixture"))).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(()->tx.execute(s->tool.run(true,"EduPilot Test2","stale","operator-test","Approved isolated fixture"))).isInstanceOf(IllegalArgumentException.class);
            tx.execute(s->tool.run(true,"EduPilot Test2",report.token(),"operator-test","Approved isolated fixture"));
            String initial=db.queryForObject("SELECT jsonb_agg(to_jsonb(p) ORDER BY permission)::text FROM edupilot_test.test_project_actor_permission p WHERE project_id=?",String.class,Test2PermissionAttachment.PROJECT);
            tx.execute(s->tool.run(true,"EduPilot Test2",report.token(),"another-operator","Idempotent repetition"));
            assertThat(db.queryForObject("SELECT jsonb_agg(to_jsonb(p) ORDER BY permission)::text FROM edupilot_test.test_project_actor_permission p WHERE project_id=?",String.class,Test2PermissionAttachment.PROJECT)).isEqualTo(initial);
            assertThat(rows(Test2PermissionAttachment.PROJECT)).isEqualTo(6);assertThat(rows(unrelated.id())).isEqualTo(6);
            assertThat(db.queryForList("SELECT DISTINCT operator_reference FROM edupilot_test.test_project_actor_permission WHERE project_id=?",String.class,Test2PermissionAttachment.PROJECT)).containsExactly("operator-test");
            assertThat(db.queryForList("SELECT DISTINCT justification FROM edupilot_test.test_project_actor_permission WHERE project_id=?",String.class,Test2PermissionAttachment.PROJECT)).containsExactly("Approved isolated fixture");
            var narrowTool=new Test2PermissionAttachment(db,security("PROJECT_ACCESS"),grants);
            assertThatThrownBy(()->tx.execute(s->narrowTool.run(true,"EduPilot Test2",report.token(),"operator-test","Changed policy"))).isInstanceOf(IllegalArgumentException.class);
            db.update("UPDATE edupilot_test.test_project SET name='Other' WHERE id=?",Test2PermissionAttachment.PROJECT);
            assertThatThrownBy(()->tx.execute(s->tool.run(false,null,null,"operator-test","Check target"))).isInstanceOf(IllegalStateException.class);
        } finally {db.update("DELETE FROM edupilot_test.test_project_actor_permission WHERE project_id=?",Test2PermissionAttachment.PROJECT);db.update("DELETE FROM edupilot_test.test_project WHERE id=?",Test2PermissionAttachment.PROJECT);}
    }
    @Test void persistedLifecycleGrantsAuthorizeEachRouteWithoutCallingRobot() throws Exception {
        var sec=security(ALL);var p=projects(sec).createProject(request());
        var mvc=MockMvcBuilders.standaloneSetup(new CreatorProjectPermissionsTest.Probe())
                .addInterceptors(new LocalProjectWebSecurity(new LocalProjectPermissionService(sec,grants),new com.fasterxml.jackson.databind.ObjectMapper()).interceptor()).build();
        for(String action:List.of("business-validation","robot-source","publish","executions","replay"))
            mvc.perform(post("/api/test-projects/{p}/scenarios/{s}/versions/{v}/{a}",p.id(),UUID.randomUUID(),UUID.randomUUID(),action)).andExpect(status().isOk());
        // Permission resolution alone neither creates certification nor marks a project Robot-ready.
        assertThat(projects(sec).getProject(p.id()).robotConfigured()).isFalse();
        assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test.test_project_robot_resource_certification WHERE project_id=?",Long.class,p.id())).isZero();
    }
    @Test void grantsCannotBeWrittenOutsideTransaction() {
        assertThatThrownBy(()->grants.grant(security(ALL).currentActor(),UUID.randomUUID(),Set.of(PROJECT_ACCESS),"PROJECT_CREATION","operator","reason")).isInstanceOf(IllegalStateException.class);
    }
    @Test void v17CreatorCanInspectDraftAndKeywordWhileAnotherIdentityCannot() throws Exception {
        var sec=security(ALL);var p=projects(sec).createProject(request());var scenario=UUID.randomUUID();var keyword=UUID.randomUUID();
        db.update("INSERT INTO edupilot_test.test_robot_scenario(id,project_id,business_name) VALUES (?,?,'Draft')",scenario,p.id());
        var deletion=new DeletionService(db,new ProjectAccessGuard(sec,sec));
        var mvc=MockMvcBuilders.standaloneSetup(new DeletionController(deletion,sec)).setControllerAdvice(new DeletionExceptionHandler())
                .addFilters(new AdminMutationFilter("test-admin",local(ALL)))
                .addInterceptors(new LocalProjectWebSecurity(new LocalProjectPermissionService(sec,grants),new com.fasterxml.jackson.databind.ObjectMapper()).interceptor()).build();
        mvc.perform(get("/api/test-projects/{p}/deletion-eligibility",p.id()).param("type","SCENARIO").param("itemId",scenario.toString()).header(AdminMutationFilter.HEADER,"test-admin"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.allowed").value(true));
        mvc.perform(get("/api/test-projects/{p}/deletion-eligibility",p.id()).param("type","SCENARIO").param("itemId",scenario.toString()))
                .andExpect(status().isUnauthorized());
        var other=new LocalDraftSecurity(local(ALL).withProperty("edupilot.security.local-mock.actor-id",UUID.randomUUID().toString()),grants);
        assertThatThrownBy(()->new DeletionService(db,new ProjectAccessGuard(other,other)).options(new DeletionService.Key(p.id(),DeletionService.Target.SCENARIO,null,scenario))).hasMessage("PROJECT_PERMISSION_DENIED");
        // Existing project-level catalogue protection must remain conservative even with all six V17 permissions.
        var resource=UUID.fromString("00000000-0000-0000-0000-000000002001");
        db.update("INSERT INTO edupilot_test.test_project_robot_resource(project_id,resource_id,import_order) VALUES (?,?,0)",p.id(),resource);
        db.update("INSERT INTO edupilot_test.test_robot_keyword(id,project_id,resource_id,name,normalized_name,display_order) VALUES (?,?,?,'Keyword','keyword',0)",keyword,p.id(),resource);
        mvc.perform(get("/api/test-projects/{p}/deletion-eligibility",p.id()).param("type","KEYWORD").param("itemId",keyword.toString()).header(AdminMutationFilter.HEADER,"test-admin"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.allowed").value(false))
                .andExpect(jsonPath("$.blockers[0]").value("Le projet contient des scénarios et leurs références de catalogue."));
        assertThat(db.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_scenario WHERE id=?",Long.class,scenario)).isOne();
    }
}
