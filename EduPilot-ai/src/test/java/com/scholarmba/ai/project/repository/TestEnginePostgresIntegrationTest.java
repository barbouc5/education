package com.scholarmba.ai.project.repository;

import com.scholarmba.ai.project.controller.*;
import com.scholarmba.ai.project.model.*;
import com.scholarmba.ai.project.security.ProjectAccessGuard;
import com.scholarmba.ai.project.service.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Explicit scratch PostgreSQL only. No application data, Docker or Runner. */
@EnabledIfSystemProperty(named="edupilot.deletion.scratch-port", matches="55479")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TestEnginePostgresIntegrationTest {
    JdbcTemplate jdbc;
    DriverManagerDataSource source;
    TestProjectRepository projects;
    MockMvc mvc;
    UUID existing;
    String before;

    @BeforeAll void migrate() {
        String host="jdbc:postgresql://127.0.0.1:55479/";
        var admin=new JdbcTemplate(new DriverManagerDataSource(host+"postgres","deletion_test",""));
        String database="edupilot_engine_test_"+UUID.randomUUID().toString().replace("-","");
        admin.execute("CREATE DATABASE "+database);
        source=new DriverManagerDataSource(host+database,"deletion_test","");jdbc=new JdbcTemplate(source);
        flyway("17").migrate();
        existing=UUID.randomUUID();
        jdbc.update("INSERT INTO edupilot_test.test_project(id,technical_key,name,description,application_type,active,robot_configured,configuration_version,project_revision) VALUES (?,'existing-engine','Existing','Preserved','WEB',true,true,7,4)",existing);
        before=snapshot();
        assertThat(flyway("18").migrate().migrationsExecuted).isEqualTo(1);
        assertThat(flyway(null).migrate().migrationsExecuted).isEqualTo(1);
        projects=new TestProjectRepository(jdbc);
        var service=new TestProjectService(projects,new TestEnvironmentRepository(jdbc),new EnvironmentUrlValidator("web"));
        mvc=MockMvcBuilders.standaloneSetup(new TestProjectController(service,mock(ProjectAccessGuard.class)))
                .setControllerAdvice(new TestProjectExceptionHandler()).build();
    }
    @BeforeEach void restoreRegistry() {
        jdbc.update("UPDATE edupilot_test.test_engine SET active=true,label='Robot Framework' WHERE code='ROBOT_FRAMEWORK'");
    }
    @Test void availableEnginesComeFromPostgresAndExcludeUnimplementedEntries() throws Exception {
        jdbc.update("INSERT INTO edupilot_test.test_engine(code,label,active) VALUES ('UNIMPLEMENTED_TEST_ENGINE','Not supported',true) ON CONFLICT DO NOTHING");
        jdbc.update("UPDATE edupilot_test.test_engine SET label='Robot Framework — database label' WHERE code='ROBOT_FRAMEWORK'");
        mvc.perform(get("/api/test-projects/test-engines")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].code").value("ROBOT_FRAMEWORK"))
                .andExpect(jsonPath("$[0].label").value("Robot Framework — database label"));
        mvc.perform(post("/api/test-projects").contentType(MediaType.APPLICATION_JSON).content("""
                {"technicalKey":"unimplemented-active","name":"Unsupported","applicationType":"WEB","active":true,"testEngine":"UNIMPLEMENTED_TEST_ENGINE"}
                """)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PROJECT_TEST_ENGINE_UNSUPPORTED"));
        assertThat(projects.findByTechnicalKey("unimplemented-active")).isEmpty();
    }
    @Test void inactiveEngineCannotCreateButExistingProjectsRemainReadableAndEditable() throws Exception {
        jdbc.update("UPDATE edupilot_test.test_engine SET active=false WHERE code='ROBOT_FRAMEWORK'");
        mvc.perform(get("/api/test-projects/test-engines")).andExpect(status().isOk()).andExpect(content().json("[]"));
        for(String extra:List.of("",",\"testEngine\":\"ROBOT_FRAMEWORK\"")) {
            mvc.perform(post("/api/test-projects").contentType(MediaType.APPLICATION_JSON).content("{\"technicalKey\":\"inactive-engine\",\"name\":\"Inactive\",\"applicationType\":\"WEB\",\"active\":true"+extra+"}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.field").value("testEngine"));
        }
        assertThat(projects.findByTechnicalKey("inactive-engine")).isEmpty();
        assertThat(projects.findById(existing).orElseThrow().testEngine()).isEqualTo(TestEngine.ROBOT_FRAMEWORK);
        administrativeUpdatesKeepEngineAndRobotConfiguration();
    }
    Flyway flyway(String target) {
        var config=Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test").locations("classpath:db/test-platform");
        if(target!=null) config.target(target);
        return config.load();
    }
    String snapshot() {
        return jdbc.queryForObject("SELECT (to_jsonb(p)-'test_engine')::text FROM edupilot_test.test_project p WHERE id=?",String.class,existing);
    }
    @Test void upgradePreservesExistingProjectsAndAssignsRobotWithoutChangingConfiguration() {
        // Ignore new projects created by other tests in this class.
        assertThat(jdbc.queryForObject("SELECT (to_jsonb(p)-'test_engine')::text FROM edupilot_test.test_project p WHERE id=?",String.class,existing))
                .isEqualTo(before);
        assertThat(projects.findById(existing).orElseThrow().testEngine()).isEqualTo(TestEngine.ROBOT_FRAMEWORK);
    }
    @Test void repositoryReadsPersistedEngineAcrossFreshInstances() {
        assertThat(new TestProjectRepository(new JdbcTemplate(source)).findById(existing).orElseThrow().testEngine()).isEqualTo(TestEngine.ROBOT_FRAMEWORK);
        assertThat(projects.findAll()).allMatch(p->p.testEngine()==TestEngine.ROBOT_FRAMEWORK);
    }
    @Test void sqlDefaultAndConstraintsProtectEngineIdentity() {
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO edupilot_test.test_project(id,technical_key,name,application_type) VALUES (?,?,?,'WEB')",id,"p-"+id,"Default");
        assertThat(projects.findById(id).orElseThrow().testEngine()).isEqualTo(TestEngine.ROBOT_FRAMEWORK);
        assertThatThrownBy(()->jdbc.update("UPDATE edupilot_test.test_project SET test_engine='PLAYWRIGHT_NATIVE' WHERE id=?",id)).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("immutable");
        assertThatThrownBy(()->jdbc.update("INSERT INTO edupilot_test.test_project(id,technical_key,name,application_type,test_engine) VALUES (?,?,?,'WEB','PLAYWRIGHT_NATIVE')",UUID.randomUUID(),"unsupported-engine","Unsupported")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update("UPDATE edupilot_test.test_project SET test_engine=NULL WHERE id=?",id)).isInstanceOf(DataIntegrityViolationException.class);
    }
    @Test void restCreatesRobotByDefaultAndExplicitlyAndReturnsStoredEngine() throws Exception {
        for(String extra:List.of("",",\"testEngine\":\"ROBOT_FRAMEWORK\"")) {
            String key="engine-"+UUID.randomUUID();
            mvc.perform(post("/api/test-projects").contentType(MediaType.APPLICATION_JSON).content("{\"technicalKey\":\""+key+"\",\"name\":\"New\",\"applicationType\":\"WEB\",\"active\":true"+extra+"}"))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.testEngine").value("ROBOT_FRAMEWORK"));
            assertThat(projects.findByTechnicalKey(key).orElseThrow().testEngine()).isEqualTo(TestEngine.ROBOT_FRAMEWORK);
        }
    }
    @Test void restRejectsUnsupportedEngineAndEngineMutationWithoutChangingRows() throws Exception {
        mvc.perform(post("/api/test-projects").contentType(MediaType.APPLICATION_JSON).content("""
                {"technicalKey":"unsupported-rest","name":"Unsupported","applicationType":"WEB","active":true,"testEngine":"PLAYWRIGHT_NATIVE"}
                """)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PROJECT_TEST_ENGINE_UNSUPPORTED")).andExpect(jsonPath("$.field").value("testEngine"));
        String initial=jdbc.queryForObject("SELECT to_jsonb(p)::text FROM edupilot_test.test_project p WHERE id=?",String.class,existing);
        mvc.perform(put("/api/test-projects/{id}",existing).contentType(MediaType.APPLICATION_JSON).content("""
                {"technicalKey":"existing-engine","name":"Changed","applicationType":"WEB","active":true,"projectRevision":4,"testEngine":"PLAYWRIGHT_NATIVE"}
                """)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROJECT_TEST_ENGINE_IMMUTABLE"));
        assertThat(jdbc.queryForObject("SELECT to_jsonb(p)::text FROM edupilot_test.test_project p WHERE id=?",String.class,existing)).isEqualTo(initial);
        assertThat(projects.findByTechnicalKey("unsupported-rest")).isEmpty();
    }
    @Test void administrativeUpdatesKeepEngineAndRobotConfiguration() throws Exception {
        UUID id=UUID.randomUUID();String key="edit-"+id;
        jdbc.update("INSERT INTO edupilot_test.test_project(id,technical_key,name,application_type,robot_configured,configuration_version) VALUES (?,?,?,'WEB',true,8)",id,key,"Editable");
        for(int revision=1;revision<=2;revision++) {
            String extra=revision==1 ? "" : ",\"testEngine\":\"ROBOT_FRAMEWORK\"";
            mvc.perform(put("/api/test-projects/{id}",id).contentType(MediaType.APPLICATION_JSON).content("{\"technicalKey\":\""+key+"\",\"name\":\"Renamed\",\"applicationType\":\"WEB\",\"active\":true,\"projectRevision\":"+revision+extra+"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.testEngine").value("ROBOT_FRAMEWORK")).andExpect(jsonPath("$.configurationVersion").value(8)).andExpect(jsonPath("$.robotConfigured").value(true));
        }
    }
}
