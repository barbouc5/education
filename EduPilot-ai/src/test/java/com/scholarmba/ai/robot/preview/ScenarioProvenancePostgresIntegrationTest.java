package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.scenario.preparation.ScenarioPreparationRepository;
import com.scholarmba.ai.robot.scenario.provenance.*;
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
import static org.assertj.core.api.Assertions.*;

/** Archive reads only, no AI, Runner, filesystem or live certification dependencies. */
@EnabledIfSystemProperty(named = "edupilot.phase635b", matches = "true")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ScenarioProvenancePostgresIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("d3_provenance_isolated").withUsername("d3_test").withPassword("d3_test_only");
    JdbcTemplate jdbc;
    RobotScenarioPersistenceRepository scenarios;
    RobotPlanPreviewRepository previews;
    TransactionTemplate tx;
    ScenarioProvenanceService reader;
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
        assertThat(POSTGRES.isShouldBeReused()).isFalse();
    }
    Fixture fixture(boolean deterministic) {
        return tx.execute(status -> {
            var e = evidence();
            e = change(change(e, "createdAt", Instant.now().minusSeconds(2000)), "expiresAt", Instant.now().minusSeconds(1000));
            var scenario = scenarios.createScenario(UUID.randomUUID(), PROJECT, "D3", ACTOR.id());
            var version = scenarios.createVersion(UUID.randomUUID(), scenario.id(), PROJECT, 1, "Archive", CODEC.encode(ASSEMBLY.plan()),
                    "*** Test Cases ***\nArchive\n    No Operation\n", "a".repeat(64), CATALOG.configurationVersion());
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
    @Test void deterministicExpiredConsumedDraftReadWithoutV4OrWrites() {
        var f = fixture(true);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM edupilot_test.test_project_robot_resource_certification", Integer.class)).isZero();
        var before = snapshot(); var result = read(f);
        assertThat(result.kind()).isEqualTo(ScenarioProvenanceService.Kind.DETERMINISTIC);
        assertThat(result.robotPlanAssembly()).isEqualTo(f.evidence().assembly()); assertThat(snapshot()).isEqualTo(before);
    }
    @Test void publishedAndArchivedRemainReadableWithoutCurrentV4() {
        scenarios.archiveScenario(PROJECT, published.scenario());
        var before = snapshot(); assertThat(read(published).kind()).isEqualTo(ScenarioProvenanceService.Kind.DETERMINISTIC);
        assertThat(snapshot()).isEqualTo(before);
    }
    @Test void historicalVersionWithSourceDoesNotRequireProvenance() {
        var f = fixture(false); var before = snapshot();
        assertThat(read(f).kind()).isEqualTo(ScenarioProvenanceService.Kind.HISTORICAL); assertThat(read(f).robotPlanAssembly()).isNull();
        assertThat(snapshot()).isEqualTo(before);
    }
    @ParameterizedTest @ValueSource(strings = {"hash", "evidence", "plan", "previewHash", "binding"})
    void persistedCorruptionReturnsIntegrityErrorWithoutWrites(String field) {
        var f = fixture(true);
        switch (field) {
            case "hash" -> jdbc.update("UPDATE edupilot_test.test_robot_scenario_provenance SET integrity_hash = ? WHERE version_id = ?", "0".repeat(64), f.version());
            case "evidence" -> jdbc.update("UPDATE edupilot_test.test_robot_scenario_provenance SET evidence = '{}'::jsonb WHERE version_id = ?", f.version());
            case "plan" -> jdbc.update("UPDATE edupilot_test.test_robot_scenario_version SET robot_plan = '{}'::jsonb WHERE id = ?", f.version());
            case "previewHash" -> jdbc.update("UPDATE edupilot_test.test_robot_plan_preview SET integrity_hash = ? WHERE id = ?", "0".repeat(64), f.evidence().id());
            case "binding" -> jdbc.update("UPDATE edupilot_test.test_robot_plan_preview SET version_id = ? WHERE id = ?", published.version(), f.evidence().id());
        }
        var before = snapshot(); assertThatThrownBy(() -> read(f)).hasMessage("SCENARIO_PROVENANCE_INTEGRITY_INVALID");
        assertThat(snapshot()).isEqualTo(before);
    }
    @Test void wrongProjectScenarioOrVersionReturns404() {
        var f = fixture(true);
        assertThatThrownBy(() -> reader.read(other, f.scenario(), f.version())).hasMessage("SCENARIO_NOT_FOUND");
        assertThatThrownBy(() -> reader.read(PROJECT, UUID.randomUUID(), f.version())).hasMessage("SCENARIO_NOT_FOUND");
        assertThatThrownBy(() -> reader.read(PROJECT, f.scenario(), UUID.randomUUID())).hasMessage("SCENARIO_VERSION_NOT_FOUND");
        assertThatThrownBy(() -> reader.read(PROJECT, published.scenario(), f.version())).hasMessage("SCENARIO_VERSION_NOT_FOUND");
    }
}
