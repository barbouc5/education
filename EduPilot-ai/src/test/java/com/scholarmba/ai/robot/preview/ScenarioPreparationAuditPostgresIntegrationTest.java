package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.scenario.preparation.ScenarioPreparationRepository;
import com.scholarmba.ai.robot.scenario.provenance.*;
import com.scholarmba.ai.robot.scenario.audit.*;
import com.scholarmba.ai.robot.scenario.preparation.*;
import static com.scholarmba.ai.robot.scenario.preparation.PreparationContracts.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import java.time.*;
import java.util.*;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.*;
import static com.scholarmba.ai.robot.preview.ScenarioPreparationAuditServiceTest.changeAudit;
import static org.assertj.core.api.Assertions.*;

/** Archive reads only, no AI, Runner, filesystem or live certification dependencies. */
@EnabledIfSystemProperty(named = "edupilot.phase635b", matches = "true")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ScenarioPreparationAuditPostgresIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("d5_audits_isolated").withUsername("d3_test").withPassword("d3_test_only");
    JdbcTemplate jdbc;
    RobotScenarioPersistenceRepository scenarios;
    RobotPlanPreviewRepository previews;
    TransactionTemplate tx;
    ScenarioProvenanceService reader;
    ScenarioPreparationAuditService auditReader;
    ScenarioPreparationRepository audits;
    Fixture published;
    final UUID other = UUID.randomUUID();
    record Fixture(UUID scenario, UUID version, PreviewEvidence evidence) { }

    @BeforeAll void isolatedDatabase() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var flyway = Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .locations("classpath:db/test-platform").target("9").load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(9);
        jdbc = new JdbcTemplate(source); scenarios = new RobotScenarioPersistenceRepository(jdbc); previews = new RobotPlanPreviewRepository(jdbc);
        var manager = new DataSourceTransactionManager(source); tx = new TransactionTemplate(manager);
        // An archived published snapshot predating V11 must remain readable after the unchanged upgrade.
        published = fixture(true);
        scenarios.markPublished(PROJECT, published.version(), "archive.robot", Instant.now()).orElseThrow();
        assertThat(Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .locations("classpath:db/test-platform").load().migrate().migrationsExecuted).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.flyway_schema_history WHERE success AND version IS NOT NULL", Integer.class)).isEqualTo(11);
        jdbc.update("INSERT INTO edupilot_test.test_project(id, technical_key, name, application_type) VALUES (?, 'd3-other', 'Other', 'ANGULAR_SPRING')", other);
        ProjectAuthorizationService permissions = (actor, project, permission) -> {
            if ((!PROJECT.equals(project) && !other.equals(project)) || !ACTOR.equals(actor)) throw new PreviewException(403, "PROJECT_PERMISSION_DENIED");
        };
        var factory = new ProxyFactory(new ScenarioProvenanceService(() -> ACTOR, permissions, new TestProjectRepository(jdbc), scenarios,
                new ScenarioPreparationRepository(jdbc), CODEC));
        factory.setProxyTargetClass(true); factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        reader = (ScenarioProvenanceService) factory.getProxy();
        audits = new ScenarioPreparationRepository(jdbc);
        var auditFactory = new ProxyFactory(new ScenarioPreparationAuditService(reader,audits,scenarios,CODEC));
        auditFactory.setProxyTargetClass(true); auditFactory.addAdvice(new TransactionInterceptor(manager,new AnnotationTransactionAttributeSource()));
        auditReader=(ScenarioPreparationAuditService)auditFactory.getProxy();
        assertThat(POSTGRES.isShouldBeReused()).isFalse();
    }
    Fixture fixture(boolean deterministic) {
        return tx.execute(status -> {
            var e = evidence();
            e = change(change(e, "createdAt", Instant.now().minusSeconds(2000)), "expiresAt", Instant.now().minusSeconds(1000));
            var scenario = scenarios.createScenario(UUID.randomUUID(), PROJECT, "D3", ACTOR.id());
            var version = scenarios.createVersion(UUID.randomUUID(), scenario.id(), PROJECT, 1, "Archive", CODEC.encode(ASSEMBLY.plan()),
                    "*** Test Cases ***\nArchive\n    No Operation\n", ScenarioSourcePreparationService.sha256("*** Test Cases ***\nArchive\n    No Operation\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)), CATALOG.configurationVersion());
            if (deterministic) {
                previews.insert(e, CODEC.encode(e), CODEC.hash(e)); previews.provenance(version.id(), e, CODEC.encode(e), CODEC.hash(e));
                previews.consume(PROJECT, e.id(), "b".repeat(64), scenario.id(), version.id());
            }
            return new Fixture(scenario.id(), version.id(), e);
        });
    }
    ScenarioProvenanceService.Receipt read(Fixture f) { return reader.read(PROJECT, f.scenario(), f.version()); }
    List<String> snapshot() {
        var result = new ArrayList<String>();
        for (var table : List.of("test_robot_scenario", "test_robot_scenario_version", "test_robot_scenario_provenance", "test_robot_plan_preview",
                "test_project_robot_resource_certification", "test_robot_business_validation", "test_robot_source_preparation", "test_robot_publication_operation"))
            result.add(jdbc.queryForObject("SELECT coalesce(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text), '[]'::jsonb)::text FROM edupilot_test." + table + " t", String.class));
        return result;
    }
    ScenarioPreparationAuditService.Receipt audit(Fixture f) { return auditReader.read(PROJECT,f.scenario(),f.version()); }
    BusinessValidation validation(Fixture f, UUID id, String key, Instant at) {
        String content="a".repeat(64);
        return new BusinessValidation(id,PROJECT,f.scenario(),f.version(),content,ACTOR,key,
                CODEC.hash(Map.of("projectId",PROJECT,"scenarioId",f.scenario(),"versionId",f.version(),"actor",ACTOR,"contentHash",content)),at.truncatedTo(java.time.temporal.ChronoUnit.MICROS));
    }
    SourcePreparation preparation(Fixture f, BusinessValidation validation) {
        var version=scenarios.findVersionById(PROJECT,f.version()).orElseThrow();
        return new SourcePreparation(PROJECT,f.scenario(),f.version(),validation.id(),validation.contentHash(),ACTOR,
                CODEC.hash(Map.of("projectId",PROJECT,"scenarioId",f.scenario(),"versionId",f.version(),"validationId",validation.id(),"actor",ACTOR,"contentHash",validation.contentHash())),
                version.robotSourceSha256(),version.robotSource().getBytes(java.nio.charset.StandardCharsets.UTF_8).length,"old-generator","b".repeat(64),Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS));
    }
    @Test void noAuditDespiteExistingSourceIsExplicitAndReadOnly() {
        var f=fixture(true);var before=snapshot();var r=audit(f);
        assertThat(r.businessValidations()).isEmpty();assertThat(r.sourcePreparation()).isNull();assertThat(snapshot()).isEqualTo(before);
    }
    @Test void multipleValidationsAreReturnedInDateThenIdOrder() {
        var f=fixture(true);String suffix=UUID.randomUUID().toString();
        var a=validation(f,UUID.fromString("80000000-0000-0000-0000-000000000000"),suffix+"a",Instant.EPOCH);
        var b=validation(f,UUID.fromString("00000000-0000-0000-0000-000000000001"),suffix+"b",Instant.EPOCH);
        var c=validation(f,UUID.randomUUID(),suffix+"c",Instant.EPOCH.plusSeconds(1));
        tx.executeWithoutResult(s->{for(var v:List.of(c,a,b))audits.insertValidation(v,CODEC.hash(v));});
        var before=snapshot();assertThat(audit(f).businessValidations()).containsExactly(b,a,c);assertThat(snapshot()).isEqualTo(before);
    }
    @ParameterizedTest @ValueSource(strings={"DRAFT","PUBLISHED","ARCHIVED"})
    void persistedPreparationReadableWithoutCurrentV4OrPreviewTtl(String state) {
        var f=state.equals("DRAFT")?fixture(true):published;
        var v=validation(f,UUID.randomUUID(),UUID.randomUUID().toString(),Instant.now());
        tx.executeWithoutResult(s->{audits.insertValidation(v,CODEC.hash(v));if(audits.preparation(PROJECT,f.version()).isEmpty()){var p=preparation(f,v);audits.insertPreparation(p,CODEC.hash(p));}});
        if(state.equals("ARCHIVED"))scenarios.archiveScenario(PROJECT,f.scenario());
        var before=snapshot();var r=audit(f);assertThat(r.businessValidations()).contains(v);assertThat(r.sourcePreparation()).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_project_robot_resource_certification",Integer.class)).isZero();assertThat(snapshot()).isEqualTo(before);
    }
    @ParameterizedTest @ValueSource(strings={"validationHash","preparationHash","linkedContent","source","provenance"})
    void persistedCorruptionIsNeverReportedAsAbsence(String anomaly) {
        var f=fixture(true);var v=validation(f,UUID.randomUUID(),UUID.randomUUID().toString(),Instant.now());
        var p=preparation(f,v);
        if(anomaly.equals("linkedContent")) { p=changeAudit(p,"contentHash","0".repeat(64));p=changeAudit(p,"requestHash",CODEC.hash(Map.of("projectId",PROJECT,"scenarioId",f.scenario(),"versionId",f.version(),"validationId",v.id(),"actor",ACTOR,"contentHash",p.contentHash()))); }
        final var stored=p;
        tx.executeWithoutResult(s->{audits.insertValidation(v,anomaly.equals("validationHash")?"0".repeat(64):CODEC.hash(v));audits.insertPreparation(stored,anomaly.equals("preparationHash")?"0".repeat(64):CODEC.hash(stored));});
        if(anomaly.equals("source"))jdbc.update("UPDATE edupilot_test.test_robot_scenario_version SET robot_source = robot_source || 'altered' WHERE id = ?",f.version());
        if(anomaly.equals("provenance"))jdbc.update("UPDATE edupilot_test.test_robot_scenario_provenance SET integrity_hash = ? WHERE version_id = ?","0".repeat(64),f.version());
        var before=snapshot();assertThatThrownBy(()->audit(f)).isInstanceOfSatisfying(PreviewException.class,e->assertThat(e.status()).isEqualTo(409));assertThat(snapshot()).isEqualTo(before);
    }
    @Test void provenanceMissingOrWrongScopeNeverReturnsEmptyAudits() {
        var f=fixture(true); var historical=fixture(false);
        assertThatThrownBy(()->audit(historical)).hasMessage("DETERMINISTIC_PROVENANCE_REQUIRED");
        assertThatThrownBy(()->auditReader.read(other,f.scenario(),f.version())).hasMessage("SCENARIO_NOT_FOUND");
        assertThatThrownBy(()->auditReader.read(PROJECT,published.scenario(),f.version())).hasMessage("SCENARIO_VERSION_NOT_FOUND");
        assertThatThrownBy(()->auditReader.read(PROJECT,f.scenario(),UUID.randomUUID())).hasMessage("SCENARIO_VERSION_NOT_FOUND");
    }
    @Test void deniedPermissionProducesNoWrites() {
        var f=fixture(true);var before=snapshot();
        var denied=new ScenarioProvenanceService(()->ACTOR,(a,p,permission)->{throw new PreviewException(403,"PROJECT_PERMISSION_DENIED");},new TestProjectRepository(jdbc),scenarios,audits,CODEC);
        var deniedReader=new ScenarioPreparationAuditService(denied,audits,scenarios,CODEC);
        assertThatThrownBy(()->tx.execute(s->deniedReader.read(PROJECT,f.scenario(),f.version()))).hasMessage("PROJECT_PERMISSION_DENIED");assertThat(snapshot()).isEqualTo(before);
    }
    @Test void databaseRejectsCrossVersionValidationLink() {
        var a=fixture(true); var b=fixture(true);var v=validation(a,UUID.randomUUID(),UUID.randomUUID().toString(),Instant.now());
        tx.executeWithoutResult(s->audits.insertValidation(v,CODEC.hash(v)));
        var p=preparation(b,v);var before=snapshot();
        assertThatThrownBy(()->tx.executeWithoutResult(s->audits.insertPreparation(p,CODEC.hash(p)))).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(snapshot()).isEqualTo(before);
    }
}
