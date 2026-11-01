package com.scholarmba.ai.robot.catalog.admin.service;

import com.fasterxml.jackson.databind.*;
import com.scholarmba.ai.project.dto.ProjectRequest;
import com.scholarmba.ai.project.repository.*;
import com.scholarmba.ai.project.service.*;
import com.scholarmba.ai.robot.catalog.*;
import com.scholarmba.ai.robot.catalog.admin.repository.*;
import com.scholarmba.ai.robot.catalog.certification.*;
import com.scholarmba.ai.robot.catalog.project.*;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real PostgreSQL + real V4 verifier, with a signed simulated Runner. Never a physical certification. */
@EnabledIfSystemProperty(named="edupilot.provisioning.jdbc-url",
        matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/edupilot_provisioning_test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StandardRobotCatalogProvisioningPostgresTest {
    @Configuration @EnableTransactionManagement(proxyTargetClass=true)
    static class Transactions { }
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private TestProjectRepository projects;
    private StandardRobotCatalogProvisioning initializer;
    private LocalProjectCatalogProvisioning worker;
    private LocalDemoCatalogPreparationService preparation;
    private ProjectRobotCatalogService catalogs;
    private RunnerCertificationClient runner;
    private CertificationVerifier verifier;
    private ObjectMapper json;
    private KeyPair keys;
    private AnnotationConfigApplicationContext context;

    @BeforeAll
    void setup() throws Exception {
        var ds = new DriverManagerDataSource(System.getProperty("edupilot.provisioning.jdbc-url"), "provisioning_test", "");
        jdbc = new JdbcTemplate(ds);
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("edupilot_provisioning_test");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.schemata WHERE schema_name='edupilot_test'", Integer.class)).isZero();
        Flyway.configure().dataSource(ds).schemas("edupilot_test").defaultSchema("edupilot_test")
                .locations("classpath:db/test-platform").load().migrate();
        var manager = new DataSourceTransactionManager(ds);
        tx = new TransactionTemplate(manager);
        projects = new TestProjectRepository(jdbc);
        var reads = new ProjectRobotCatalogAdminReadService(projects, new RobotCatalogAdminRepository(jdbc), new RobotResourceRegistryRepository(jdbc));
        var writes = new RobotCatalogAdminWriteRepository(jdbc);
        var validation = new ProjectRobotCatalogValidationService(reads);
        var admin = new ProjectRobotCatalogAdminService(projects, new RobotCatalogAdminRepository(jdbc), writes, reads, validation);
        json = new ObjectMapper().findAndRegisterModules();
        keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var props = new CertificationProperties();
        props.setRunnerId("simulated-runner"); props.setKeyId("test-key"); props.setImageDigest("sha256:"+"b".repeat(64));
        props.setPublicKey(Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()));
        verifier = new CertificationVerifier(props, json);
        var certifications = new CertificationRepository(jdbc);
        catalogs = new ProjectRobotCatalogService(projects, new RobotResourceRepository(jdbc), new ProjectRobotKeywordRepository(jdbc),
                new ProjectRobotProfileRepository(jdbc), reads, new CertifiedCatalogEligibilityService(certifications, verifier, json));
        runner = mock(RunnerCertificationClient.class);
        when(runner.certify(any(), anyLong(), anyString(), any())).thenAnswer(call -> signed(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3)));
        var certification = new RobotCatalogCertificationService(reads, runner, verifier, certifications, writes, json, tx);
        var proof = new RobotCatalogPhysicalProofService(reads, certifications, verifier, writes, tx, json);
        var env = new MockEnvironment(); env.setActiveProfiles("local");
        var prep = new LocalDemoCatalogPreparationService(UUID.fromString("00000000-0000-0000-0000-000000000001"),
                reads, validation, admin, certification, proof, catalogs, env);
        preparation = prep;
        var definitions = new RobotKeywordCatalogService(json); definitions.initialize();
        context = new AnnotationConfigApplicationContext();
        env.setProperty("edupilot.local.catalog-preparation.enabled", "true");
        env.setProperty("edupilot.local.catalog-provisioning.initial-delay-ms", "3600000");
        context.setEnvironment(env);
        context.register(Transactions.class);
        context.registerBean("transactionManager", DataSourceTransactionManager.class, () -> manager);
        context.registerBean(StandardRobotCatalogProvisioning.class, () -> new StandardRobotCatalogProvisioning(jdbc, writes, definitions, context));
        context.registerBean(LocalProjectCatalogProvisioning.class, () -> new LocalProjectCatalogProvisioning(jdbc, prep, catalogs, env));
        context.refresh();
        initializer = context.getBean(StandardRobotCatalogProvisioning.class);
        worker = context.getBean(LocalProjectCatalogProvisioning.class);
    }

    @AfterAll void close() { if (context != null) context.close(); }

    private UUID emptyProject() {
        UUID p = UUID.randomUUID();
        jdbc.update("INSERT INTO edupilot_test.test_project(id,technical_key,name,application_type) VALUES (?,?,'Test','ANGULAR_SPRING')", p, "test-"+p);
        return p;
    }
    private UUID provision() { UUID p=emptyProject(); initializer.initializeIfAbsent(p); return p; }
    private String state(UUID p) { return jdbc.queryForObject("SELECT state FROM edupilot_test.test_project_robot_provisioning WHERE project_id=?", String.class, p); }
    private long certificates(UUID p) { return jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_project_robot_resource_certification WHERE project_id=?", Long.class, p); }

    @Test void createsAndCertifiesAfterCommitWithIndependentKeywordIds() {
        UUID a=provision(), b=provision();
        assertThat(state(a)).isEqualTo("READY"); assertThat(state(b)).isEqualTo("READY");
        var first=catalogs.loadRequiredForGeneration(a); var second=catalogs.loadRequiredForGeneration(b);
        assertThat(first.keywords()).extracting(ProjectRobotKeyword::name).containsExactly("Aller a la page EduPilot", "Verifier le shell EduPilot", "Verifier le titre de page");
        assertThat(first.keywords()).extracting(ProjectRobotKeyword::id).doesNotContainAnyElementsOf(second.keywords().stream().map(ProjectRobotKeyword::id).toList());
        assertThat(first.keywords().getFirst().arguments().getFirst().allowedValues()).contains("/eleves", "/cours");
        assertThat(certificates(a)).isEqualTo(1); assertThat(certificates(b)).isEqualTo(1);
    }

    @Test void createProjectServiceInvokesProvisionerAtomically() {
        var service = new TestProjectService(projects, new TestEnvironmentRepository(jdbc), mock(EnvironmentUrlValidator.class), null, initializer);
        var created=tx.execute(status -> service.createProject(new ProjectRequest("service-"+UUID.randomUUID(), "Nouveau", null, "ANGULAR_SPRING", true, null, null)));
        assertThat(created.robotConfigured()).isTrue(); assertThat(state(created.id())).isEqualTo("READY");
        catalogs.loadRequiredForGeneration(created.id());
    }

    @Test void replayDoesNotDuplicateOrRecertify() {
        UUID p=provision(); var ids=catalogs.loadRequiredForGeneration(p).keywords();
        assertThat(initializer.initializeIfAbsent(p)).isFalse(); worker.maintain(p); worker.resume();
        assertThat(certificates(p)).isEqualTo(1); assertThat(catalogs.loadRequiredForGeneration(p).keywords()).isEqualTo(ids);
    }

    @Test void rollbackLeavesNoPartialConfigurationAndNoRunnerCall() {
        UUID p=emptyProject();
        tx.executeWithoutResult(status -> { initializer.initializeIfAbsent(p); status.setRollbackOnly(); });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_project_robot_profile WHERE project_id=?", Integer.class, p)).isZero();
        assertThat(certificates(p)).isZero();
        assertThat(projects.findById(p).orElseThrow().robotConfigured()).isFalse();
        assertThat(initializer.initializeIfAbsent(p)).isTrue(); assertThat(state(p)).isEqualTo("READY");
    }

    @Test void runnerFailureIsBlockedAndRetryResumesWithoutDuplicatingKeywords() {
        UUID p=emptyProject();
        doThrow(new CertificationException("RUNNER_UNAVAILABLE")).when(runner).certify(eq(p), anyLong(), anyString(), any());
        initializer.initializeIfAbsent(p); assertThat(state(p)).isEqualTo("BLOCKED"); assertThat(certificates(p)).isZero();
        var endpoint = new com.scholarmba.ai.robot.catalog.admin.controller.ProjectRobotCatalogAdminController(
                null, null, null, null, null, catalogs, initializer);
        var response = endpoint.eligibility(p);
        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody().message()).contains("BLOCKED", "RUNNER_UNAVAILABLE");
        assertThatThrownBy(() -> catalogs.loadRequiredForGeneration(p)).isInstanceOf(ProjectRobotCatalogUnavailableException.class);
        doAnswer(call -> signed(p, call.getArgument(1), call.getArgument(2), call.getArgument(3))).when(runner).certify(eq(p), anyLong(), anyString(), any());
        worker.maintain(p); assertThat(state(p)).isEqualTo("READY");
        assertThat(catalogs.loadRequiredForGeneration(p).keywords()).hasSize(3);
    }

    @Test void existingHistoricalCatalogueIsNotChanged() {
        UUID historical=UUID.fromString("00000000-0000-0000-0000-000000000001");
        var before=jdbc.queryForList("SELECT * FROM edupilot_test.test_robot_keyword WHERE project_id=? ORDER BY id", historical);
        assertThat(initializer.initializeIfAbsent(historical)).isFalse();
        assertThat(jdbc.queryForList("SELECT * FROM edupilot_test.test_robot_keyword WHERE project_id=? ORDER BY id", historical)).isEqualTo(before);
    }

    @Test void partialCustomCatalogueRequiresExplicitReviewAndIsNeverCompleted() {
        UUID p=emptyProject();
        jdbc.update("INSERT INTO edupilot_test.test_project_robot_profile(project_id,catalog_version) VALUES (?,'custom')", p);
        assertThat(initializer.initializeIfAbsent(p)).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_robot_keyword WHERE project_id=?", Integer.class,p)).isZero();
        assertThatThrownBy(() -> catalogs.loadRequiredForGeneration(p)).isInstanceOf(ProjectRobotCatalogUnavailableException.class);
    }

    @Test void customizedConfigurationIsNotAutomaticallyRecertified() {
        UUID p=provision(); jdbc.update("UPDATE edupilot_test.test_project SET configuration_version=2 WHERE id=?",p);
        worker.maintain(p); assertThat(state(p)).isEqualTo("REVIEW_REQUIRED"); assertThat(certificates(p)).isEqualTo(1);
    }

    @Test void anotherProjectsAttestationCannotBeReused() throws Exception {
        UUID a=provision(), b=provision();
        var view=new ProjectRobotCatalogAdminReadService(projects,new RobotCatalogAdminRepository(jdbc),new RobotResourceRegistryRepository(jdbc)).load(b);
        var manifest=RobotCatalogManifestFactory.from(view);
        var report=signed(a,1,"test",manifest);
        assertThatThrownBy(() -> verifier.verify(report,b,1,"test",manifest)).isInstanceOf(CertificationVerifier.CertificationRejected.class);
    }

    @Test void invalidResourceIsNotCertified() {
        UUID p=provision();
        jdbc.update("UPDATE edupilot_test.test_project_robot_resource SET active=FALSE WHERE project_id=?",p);
        assertThatThrownBy(() -> catalogs.loadRequiredForGeneration(p)).isInstanceOf(ProjectRobotCatalogUnavailableException.class);
        worker.maintain(p); assertThat(state(p)).isEqualTo("BLOCKED"); assertThat(certificates(p)).isEqualTo(1);
    }

    @Test void mixedSharedAndLocalProfilesAreRejected() {
        var env=new MockEnvironment();env.setActiveProfiles("local","kubernetes");
        assertThatThrownBy(() -> new LocalProjectCatalogProvisioning(jdbc,mock(LocalDemoCatalogPreparationService.class),catalogs,env))
                .isInstanceOf(IllegalStateException.class).hasMessage("CATALOG_PROVISIONING_LOCAL_ONLY");
    }

    @Test void concurrentInitializationCreatesOneCatalogueAndOneCertification() throws Exception {
        UUID p=emptyProject();
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var a=pool.submit(() -> initializer.initializeIfAbsent(p));
            var b=pool.submit(() -> initializer.initializeIfAbsent(p));
            assertThat(List.of(a.get(20,java.util.concurrent.TimeUnit.SECONDS),b.get(20,java.util.concurrent.TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true,false);
            assertThat(state(p)).isEqualTo("READY"); assertThat(certificates(p)).isEqualTo(1);
            assertThat(catalogs.loadRequiredForGeneration(p).keywords()).hasSize(3);
        } finally { pool.shutdownNow(); }
    }

    @Test void unavailableStandardResourceRollsBackAllInitialization() {
        UUID p=emptyProject();
        jdbc.update("UPDATE edupilot_test.robot_resource SET active=FALSE WHERE technical_key='common'");
        try {
            assertThatThrownBy(() -> initializer.initializeIfAbsent(p)).isInstanceOf(IllegalStateException.class)
                    .hasMessage("STANDARD_ROBOT_RESOURCE_UNAVAILABLE");
            assertThat(projects.findById(p).orElseThrow().robotConfigured()).isFalse();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_project_robot_profile WHERE project_id=?",Integer.class,p)).isZero();
        } finally { jdbc.update("UPDATE edupilot_test.robot_resource SET active=TRUE WHERE technical_key='common'"); }
    }

    @Test void bothMappingsAssembleExactRequestedStepsOnANewCertifiedProject() {
        UUID p=provision();
        var catalog=catalogs.loadRequiredForGeneration(p);
        var registry=new com.scholarmba.ai.robot.specification.RobotCapabilityRegistry();
        var validator=new com.scholarmba.ai.robot.service.RobotPlanValidator();
        var mapper=new com.scholarmba.ai.robot.specification.DeterministicScenarioMappingService(registry,validator);
        var assembler=new com.scholarmba.ai.robot.specification.DeterministicRobotPlanAssembler(registry,validator);
        var ollama=mock(com.scholarmba.ai.ollama.OllamaClient.class);
        var analysis=new com.scholarmba.ai.robot.specification.TestSpecificationAnalysisService(ollama,json,catalogs,
                new com.scholarmba.ai.robot.specification.TestSpecificationPromptBuilder(json),
                new com.scholarmba.ai.robot.specification.BusinessUnderstandingPromptBuilder(json),
                new com.scholarmba.ai.robot.specification.BusinessUnderstandingValidator(),
                new com.scholarmba.ai.robot.specification.BusinessToRobotMappingService(),null,false,6);
        for (String page:List.of("élèves","cours")) {
            String route=page.equals("élèves") ? "/eleves" : "/cours";
            var definition=new com.scholarmba.ai.robot.specification.DeterministicScenarioDefinition("Contrôle "+page,List.of(
                    new com.scholarmba.ai.robot.specification.DeterministicScenarioDefinition.Step(com.scholarmba.ai.robot.specification.BusinessCapabilityType.NAVIGATION,Map.of("route",route)),
                    new com.scholarmba.ai.robot.specification.DeterministicScenarioDefinition.Step(com.scholarmba.ai.robot.specification.BusinessCapabilityType.PAGE_TITLE_VERIFICATION,Map.of("expectedTitle",page))));
            var deterministic=assembler.assemble(definition,mapper.map(definition,catalog),catalog);
            assertThat(deterministic.status()).isEqualTo(com.scholarmba.ai.robot.specification.RobotPlanAssemblyStatus.ASSEMBLED);
            when(ollama.generateJson(anyString())).thenReturn("""
                    {"intent":"Contrôler %s","preconditions":[],"steps":[
                    {"action":"Ouvrir la page des %s","data":[],"assertion":"La page est visible"},
                    {"action":"Vérifier le titre de page","data":["%s"],"assertion":"Le titre est %s"}],
                    "testData":[],"assertions":["Le titre est %s"],"ambiguities":[],"clarificationQuestions":[],"assumptions":[],"missingInformation":[]}
                    """.formatted(page,page,page,page,page));
            var response=analysis.analyze(p,"Ouvrir la page des "+page+" et vérifier que le titre de la page est "+page);
            assertThat(response.generationAllowed()).as("%s: %s",page,response.issues()).isTrue();
            for (var plan:List.of(deterministic.plan(),response.robotPlanAssembly().plan())) {
                assertThat(plan.steps()).hasSize(2);
                assertThat(plan.steps().get(0).keyword()).isEqualTo("Aller a la page EduPilot");
                assertThat(plan.steps().get(0).arguments()).containsExactly(route);
                assertThat(plan.steps().get(1).keyword()).isEqualTo("Verifier le titre de page");
                assertThat(plan.steps().get(1).arguments()).containsExactly(page);
            }
        }
    }

    @Test void explicitRepairInitializesOnceAndDoesNotDuplicatePhysicalRequests() {
        UUID p=emptyProject();
        var endpoint=new com.scholarmba.ai.robot.catalog.admin.controller.LocalDemoCatalogPreparationController(preparation,initializer);
        var result=endpoint.prepare(p);
        assertThat(result.status()).isEqualTo("READY"); assertThat(state(p)).isEqualTo("READY");
        assertThat(endpoint.prepare(p).alreadyReady()).isTrue();
        assertThat(certificates(p)).isEqualTo(1);
        verify(runner,times(1)).certify(eq(p),eq(1L),anyString(),any());
    }

    @Test void interruptedExplicitRepairIsResumedByTheScheduler() {
        UUID p=emptyProject(); initializer.initializeForRepair(p);
        assertThat(state(p)).isEqualTo("PENDING"); assertThat(certificates(p)).isZero();
        worker.resume(); assertThat(state(p)).isEqualTo("READY"); assertThat(certificates(p)).isEqualTo(1);
    }

    @Test void tamperedAttestationRequiresReviewWithoutReplacement() {
        UUID p=provision();
        jdbc.update("UPDATE edupilot_test.test_project_robot_resource_certification SET report='{}'::jsonb WHERE project_id=?",p);
        worker.maintain(p);
        assertThat(state(p)).isEqualTo("REVIEW_REQUIRED"); assertThat(certificates(p)).isEqualTo(1);
        assertThatThrownBy(() -> catalogs.loadRequiredForGeneration(p)).isInstanceOf(ProjectRobotCatalogUnavailableException.class);
    }

    @Test void incompatiblePhysicalResourceCannotInvalidateAnotherEligibleProject() {
        UUID existing=provision(), p=emptyProject();
        doAnswer(call -> signed(p,call.getArgument(1),call.getArgument(2),call.getArgument(3),"c".repeat(64)))
                .when(runner).certify(eq(p),anyLong(),anyString(),any());
        initializer.initializeIfAbsent(p);
        assertThat(state(p)).isEqualTo("REVIEW_REQUIRED");
        assertThat(initializer.diagnostic(p)).hasValue("REVIEW_REQUIRED: RESOURCE_SHARED_BY_ACTIVE_CATALOG");
        assertThat(catalogs.loadRequiredForGeneration(existing).resources().getFirst().sha256()).isEqualTo("a".repeat(64));
        worker.resume(); assertThat(certificates(p)).isEqualTo(1);
        assertThatThrownBy(() -> catalogs.loadRequiredForGeneration(p)).isInstanceOf(ProjectRobotCatalogUnavailableException.class);
    }

    private RunnerCertification signed(UUID p,long version,String nonce,Object manifest) throws Exception {
        return signed(p,version,nonce,manifest,"a".repeat(64));
    }

    private RunnerCertification signed(UUID p,long version,String nonce,Object manifest,String resourceHash) throws Exception {
        Map<?,?> m=(Map<?,?>)manifest;
        var resources=((List<Map<String,Object>>)m.get("resources")).stream()
                .map(r -> new RunnerCertification.Resource((String)r.get("relativePath"),resourceHash)).toList();
        var keywords=((List<Map<String,Object>>)m.get("keywords")).stream().map(k -> new RunnerCertification.Keyword(
                (String)k.get("name"),true,((List<Map<String,Object>>)k.get("arguments")).stream().map(a -> (String)a.get("name")).toList())).toList();
        Instant now=Instant.now().minusSeconds(1).truncatedTo(ChronoUnit.MICROS);
        var unsigned=new RunnerCertification(p,version,verifier.hash(manifest),"simulated-runner","fixture","sha256:"+"b".repeat(64),
                now,now.plus(1,ChronoUnit.DAYS),nonce,resources,keywords,"test-key",null);
        var canonical=json.copy().configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY,true)
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS,true).configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS,false);
        var signature=Signature.getInstance("Ed25519"); signature.initSign(keys.getPrivate()); signature.update(canonical.writeValueAsBytes(unsigned));
        return new RunnerCertification(p,version,unsigned.manifestHash(),unsigned.runnerId(),unsigned.verifierVersion(),unsigned.imageDigest(),
                now,unsigned.expiresAt(),nonce,resources,keywords,"test-key",Base64.getEncoder().encodeToString(signature.sign()));
    }
}
