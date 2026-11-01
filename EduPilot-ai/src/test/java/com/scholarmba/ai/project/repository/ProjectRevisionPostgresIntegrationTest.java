package com.scholarmba.ai.project.repository;

import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.admin.repository.*;
import com.scholarmba.ai.robot.catalog.admin.service.ProjectRobotCatalogAdminReadService;
import com.scholarmba.ai.robot.catalog.certification.*;
import com.scholarmba.ai.robot.catalog.project.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

/** Opt-in, empty scratch PostgreSQL database only. No Docker, Runner or application database. */
@EnabledIfSystemProperty(named = "edupilot.project-revision.jdbc-url",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/edupilot_project_revision_test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ProjectRevisionPostgresIntegrationTest {
    private static final UUID PROJECT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID OBSOLETE = UUID.fromString("00000000-0000-0000-0000-000000000005");
    private final UUID scenario = UUID.randomUUID(), version = UUID.randomUUID();
    private final List<String> historicalTables = List.of("test_project_robot_profile", "robot_resource",
            "test_project_robot_resource", "test_robot_keyword", "test_robot_keyword_argument",
            "test_robot_argument_allowed_value", "test_project_robot_resource_certification",
            "test_robot_scenario", "test_robot_scenario_version", "test_robot_plan_preview",
            "test_robot_scenario_provenance", "test_robot_business_validation",
            "test_robot_source_preparation", "test_robot_publication_operation");
    private JdbcTemplate jdbc;
    private TestProjectRepository projects;
    private TransactionTemplate transaction;
    private ProjectRobotCatalogService catalogs;
    private List<String> beforeMigration;

    @BeforeAll
    void migrateScratchDatabaseWithHistoricalFixtures() throws Exception {
        var source = new DriverManagerDataSource(System.getProperty("edupilot.project-revision.jdbc-url"),
                System.getProperty("edupilot.project-revision.jdbc-user", "revision_test"), "");
        jdbc = new JdbcTemplate(source);
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class))
                .isEqualTo("edupilot_project_revision_test");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.schemata WHERE schema_name='edupilot_test'", Integer.class))
                .as("Refuse to change a database containing an existing platform schema").isZero();
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        flyway(source, "13").migrate();
        jdbc.update("UPDATE edupilot_test.test_project SET configuration_version=4 WHERE id=?", PROJECT);
        jdbc.update("UPDATE edupilot_test.test_project_robot_profile SET validated_configuration_version=4, "
                + "validated_at=CURRENT_TIMESTAMP - INTERVAL '1 minute', activated_at=CURRENT_TIMESTAMP, "
                + "catalog_configured=TRUE, resources_configured=TRUE, design_enabled=TRUE WHERE project_id=?", PROJECT);
        jdbc.update("UPDATE edupilot_test.robot_resource SET sha256=?, physical_verified_at=CURRENT_TIMESTAMP", "a".repeat(64));

        var adminRepository = new RobotCatalogAdminRepository(jdbc);
        var view = new ProjectRobotCatalogAdminView(PROJECT, 4, true, adminRepository.findProfile(PROJECT).orElseThrow(),
                adminRepository.findAssociatedResources(PROJECT), adminRepository.findKeywords(PROJECT));
        var key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var properties = new CertificationProperties();
        properties.setRunnerId("fixture-runner"); properties.setKeyId("fixture-key");
        properties.setImageDigest("sha256:" + "b".repeat(64));
        properties.setPublicKey(Base64.getEncoder().encodeToString(key.getPublic().getEncoded()));
        var json = new ObjectMapper().findAndRegisterModules();
        var verifier = new CertificationVerifier(properties, json);
        Instant verified = Instant.now().minusSeconds(5).truncatedTo(ChronoUnit.MICROS);
        var resources = view.resources().stream().filter(r -> r.registryActive() && Boolean.TRUE.equals(r.associationActive()))
                .map(r -> new RunnerCertification.Resource(r.relativePath(), r.sha256())).toList();
        var keywords = view.keywords().stream().filter(k -> k.active())
                .map(k -> new RunnerCertification.Keyword(k.name(), true, k.arguments().stream().map(a -> a.name()).toList())).toList();
        var unsigned = new RunnerCertification(PROJECT, 4, verifier.hash(RobotCatalogManifestFactory.from(view)),
                properties.getRunnerId(), "fixture", properties.getImageDigest(), verified, verified.plus(10, ChronoUnit.DAYS),
                "fixture-nonce", resources, keywords, properties.getKeyId(), null);
        var canonical = json.copy().configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
                .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);
        var signer = Signature.getInstance("Ed25519"); signer.initSign(key.getPrivate());
        signer.update(canonical.writeValueAsBytes(unsigned));
        var signed = new RunnerCertification(unsigned.projectId(), unsigned.configurationVersion(), unsigned.manifestHash(),
                unsigned.runnerId(), unsigned.verifierVersion(), unsigned.imageDigest(), unsigned.verifiedAt(), unsigned.expiresAt(),
                unsigned.nonce(), resources, keywords, unsigned.keyId(), Base64.getEncoder().encodeToString(signer.sign()));
        var certifications = new CertificationRepository(jdbc);
        certifications.insert(UUID.randomUUID(), PROJECT, 4, signed.manifestHash(), signed.runnerId(), signed.verifierVersion(),
                signed.imageDigest(), signed.keyId(), signed.verifiedAt(), signed.expiresAt(), signed.nonce(),
                verifier.hash(signed), signed.signature(), canonical.writeValueAsString(signed));
        seedHistoricalPublication(verifier.hash(signed));
        // Representative P3.7 mismatch: the migration must preserve it, not silently repair it.
        jdbc.update("INSERT INTO edupilot_test.test_project(id,technical_key,name,application_type,robot_configured,configuration_version) "
                + "VALUES (?,'obsolete-project','Obsolete','WEB',TRUE,5)", OBSOLETE);
        jdbc.update("INSERT INTO edupilot_test.test_project_robot_profile(project_id,catalog_version,catalog_configured,resources_configured,validated_configuration_version,validated_at,activated_at) "
                + "VALUES (?,'1.0',TRUE,TRUE,4,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", OBSOLETE);
        beforeMigration = snapshot(true);
        assertThat(flyway(source, "14").migrate().migrationsExecuted).isEqualTo(1);
        assertThat(snapshot(true)).isEqualTo(beforeMigration); // V14 itself preserves the old rows.
        flyway(source, null).migrate(); // Runtime repositories use the latest schema, including engine identity.
        beforeMigration = snapshot(true);
        projects = new TestProjectRepository(jdbc);
        var read = new ProjectRobotCatalogAdminReadService(projects, adminRepository, new RobotResourceRegistryRepository(jdbc));
        catalogs = new ProjectRobotCatalogService(projects, new RobotResourceRepository(jdbc),
                new ProjectRobotKeywordRepository(jdbc), new ProjectRobotProfileRepository(jdbc), read,
                new CertifiedCatalogEligibilityService(certifications, verifier, json));
    }

    private Flyway flyway(DriverManagerDataSource source, String target) {
        var config = Flyway.configure().dataSource(source).schemas("edupilot_test").defaultSchema("edupilot_test")
                .createSchemas(true).locations("classpath:db/test-platform");
        if (target != null) config.target(target);
        return config.load();
    }

    private void seedHistoricalPublication(String certificationHash) throws Exception {
        UUID preview = UUID.randomUUID(), validation = UUID.randomUUID(), actor = UUID.randomUUID(), operation = UUID.randomUUID();
        String source = "*** Test Cases ***\nHistorical\n    No Operation\n";
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8)));
        transaction.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO edupilot_test.test_robot_scenario(id,project_id,business_name) VALUES (?,?,'Historical V1')", scenario, PROJECT);
            jdbc.update("INSERT INTO edupilot_test.test_robot_scenario_version(id,scenario_id,project_id,version_number,business_description,robot_plan,robot_source,robot_source_sha256,catalog_configuration_version) "
                    + "VALUES (?,?,?,1,'Historical','{}',?,?,4)", version, scenario, PROJECT, source, hash);
            jdbc.update("INSERT INTO edupilot_test.test_robot_plan_preview(id,project_id,actor_id,actor_origin,expires_at,evidence,integrity_hash) "
                    + "VALUES (?,?,?,'SIMULATED',CURRENT_TIMESTAMP + INTERVAL '1 day','{\"catalogConfigurationVersion\":4}',?)", preview, PROJECT, actor, hash);
            jdbc.update("INSERT INTO edupilot_test.test_robot_scenario_provenance(version_id,project_id,preview_id,actor_id,actor_origin,evidence,integrity_hash) "
                    + "VALUES (?,?,?,?,'SIMULATED','{\"catalogConfigurationVersion\":4}',?)", version, PROJECT, preview, actor, hash);
            jdbc.update("INSERT INTO edupilot_test.test_robot_business_validation(id,project_id,scenario_id,version_id,content_hash,actor_id,actor_origin,idempotency_key,request_hash,validated_at,integrity_hash) "
                    + "VALUES (?,?,?,?,?,?,'SIMULATED','fixture',?,CURRENT_TIMESTAMP,?)", validation, PROJECT, scenario, version, hash, actor, hash, hash);
            jdbc.update("INSERT INTO edupilot_test.test_robot_source_preparation(version_id,project_id,scenario_id,validation_id,content_hash,actor_id,actor_origin,request_hash,source_sha256,source_bytes,generator_version,certification_hash,prepared_at,integrity_hash) "
                    + "VALUES (?,?,?,?,?,?,'SIMULATED',?,?,?,'fixture',?,CURRENT_TIMESTAMP,?)", version, PROJECT, scenario, validation, hash, actor, hash, hash, source.getBytes(StandardCharsets.UTF_8).length, certificationHash, hash);
            String reservation = "{\"fileName\":\"historical.robot\",\"sourceSha256\":\"" + hash + "\"}";
            jdbc.update("INSERT INTO edupilot_test.test_robot_publication_operation(id,project_id,scenario_id,version_id,reservation,integrity_hash,state) "
                    + "VALUES (?,?,?,?,CAST(? AS jsonb),?,'RESERVED')", operation, PROJECT, scenario, version, reservation, hash);
            jdbc.update("UPDATE edupilot_test.test_robot_publication_operation SET state='ARTIFACT_READY' WHERE id=?", operation);
            jdbc.update("UPDATE edupilot_test.test_robot_scenario_version SET publication_status='PUBLISHED', published_suite_reference='historical.robot', published_at=CURRENT_TIMESTAMP WHERE id=?", version);
            jdbc.update("UPDATE edupilot_test.test_robot_publication_operation SET state='PUBLISHED', published_at=CURRENT_TIMESTAMP WHERE id=?", operation);
        });
    }

    private List<String> snapshot(boolean includeProjects) {
        List<String> result = new ArrayList<>();
        for (String table : historicalTables)
            result.add(jdbc.queryForObject("SELECT coalesce(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text),'[]'::jsonb)::text FROM edupilot_test." + table + " t", String.class));
        if (includeProjects) result.add(jdbc.queryForObject("SELECT jsonb_agg(to_jsonb(t)-'project_revision' ORDER BY id)::text FROM edupilot_test.test_project t", String.class));
        return result;
    }

    @Test @Order(1)
    void additiveMigrationPreservesAllHistoricalColumnsAndInitializesIndependentRevision() {
        assertThat(snapshot(true)).isEqualTo(beforeMigration);
        assertThat(projects.findById(PROJECT).orElseThrow().projectRevision()).isEqualTo(1);
        assertThat(projects.findById(PROJECT).orElseThrow().configurationVersion()).isEqualTo(4);
        assertThat(projects.findById(OBSOLETE).orElseThrow().configurationVersion()).isEqualTo(5);
        assertThat(projects.findById(OBSOLETE).orElseThrow().projectRevision()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT validated_configuration_version FROM edupilot_test.test_project_robot_profile WHERE project_id=?", Long.class, OBSOLETE)).isEqualTo(4);
        assertThatThrownBy(() -> jdbc.update("UPDATE edupilot_test.test_project SET project_revision=0 WHERE id=?", PROJECT))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @ParameterizedTest @ValueSource(strings = {"identical", "name", "description", "applicationType"}) @Order(2)
    void administrativeSavesPreserveSignedCertificationPublishedVersionAndAudits(String change) {
        var before = snapshot(false);
        var current = projects.findById(PROJECT).orElseThrow();
        var saved = projects.update(PROJECT, change.equals("name") ? "Renamed" : current.name(),
                change.equals("description") ? "Changed description" : current.description(),
                change.equals("applicationType") ? "WEB" : current.applicationType(), true, current.projectRevision()).orElseThrow();
        assertThat(saved.configurationVersion()).isEqualTo(4);
        assertThat(saved.projectRevision()).isEqualTo(current.projectRevision() + 1);
        assertThat(snapshot(false)).isEqualTo(before);
        assertThat(catalogs.loadRequiredForGeneration(PROJECT).configurationVersion()).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT catalog_configuration_version FROM edupilot_test.test_robot_scenario_version WHERE id=?", Long.class, version)).isEqualTo(4);
    }

    @Test @Order(3)
    void concurrentSavesWithSameAdministrativeRevisionHaveExactlyOneWinner() throws Exception {
        var fresh = projects.insert(new TestProject(UUID.randomUUID(), "race-project", "Race", null, "WEB", true, false, 1, 1, Instant.now(), Instant.now()));
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> save = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return projects.update(fresh.id(), "Race", null, "WEB", true, fresh.projectRevision()).isPresent();
            };
            var a = pool.submit(save); var b = pool.submit(save);
            assertThat(List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS))).containsExactlyInAnyOrder(true, false);
        }
        assertThat(projects.findById(fresh.id()).orElseThrow().projectRevision()).isEqualTo(2);
        assertThat(projects.findById(fresh.id()).orElseThrow().configurationVersion()).isEqualTo(1);
    }

    @Test @Order(4)
    void technicalVersionAndAdministrativeRevisionRemainIndependentWithoutLostUpdates() {
        var fresh = projects.insert(new TestProject(UUID.randomUUID(), "technical-project", "Technical", null, "WEB", true, false, 1, 1, Instant.now(), Instant.now()));
        var writes = new RobotCatalogAdminWriteRepository(jdbc);
        assertThat(writes.advanceVersion(fresh.id(), 1)).isTrue();
        assertThat(writes.advanceVersion(fresh.id(), 1)).isFalse();
        var saved = projects.update(fresh.id(), "Renamed", null, "WEB", true, 1).orElseThrow();
        assertThat(saved.configurationVersion()).isEqualTo(2);
        assertThat(saved.projectRevision()).isEqualTo(2);
        assertThat(projects.update(fresh.id(), "Stale", null, "WEB", true, 1)).isEmpty();
        assertThat(writes.advanceVersion(fresh.id(), 2)).isTrue();
        assertThat(projects.findById(fresh.id()).orElseThrow().projectRevision()).isEqualTo(2);
    }

    @Test @Order(5)
    void actualCatalogVersionAdvanceStillInvalidatesValidationAndRefusesOldPublicationContext() {
        var before = projects.findById(PROJECT).orElseThrow();
        var writes = new RobotCatalogAdminWriteRepository(jdbc);
        transaction.executeWithoutResult(status -> {
            assertThat(writes.advanceVersion(PROJECT, 4)).isTrue();
            writes.invalidate(PROJECT, false);
        });
        var after = projects.findById(PROJECT).orElseThrow();
        assertThat(after.configurationVersion()).isEqualTo(5);
        assertThat(after.projectRevision()).isEqualTo(before.projectRevision());
        assertThatThrownBy(() -> catalogs.loadRequiredForGeneration(PROJECT))
                .isInstanceOf(com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException.class);
        assertThat(jdbc.queryForObject("SELECT validated_configuration_version IS NULL FROM edupilot_test.test_project_robot_profile WHERE project_id=?", Boolean.class, PROJECT)).isTrue();
        assertThat(jdbc.queryForObject("SELECT configuration_version FROM edupilot_test.test_project_robot_resource_certification WHERE project_id=?", Long.class, PROJECT)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT catalog_configuration_version FROM edupilot_test.test_robot_scenario_version WHERE id=?", Long.class, version)).isEqualTo(4);
    }
}
