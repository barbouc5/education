package com.scholarmba.ai.robot.scenario.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.model.GeneratedRobotScenario;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.service.RobotFileGenerator;
import com.scholarmba.ai.robot.service.RobotPlanParser;
import com.scholarmba.ai.robot.service.RobotSuitePublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RobotScenarioManagementServiceTest {
    private static final UUID PROJECT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private RobotScenarioPersistenceRepository repository;
    private ProjectRobotCatalogService catalogs;
    private RobotPlanParser plans;
    private RobotFileGenerator files;
    private RobotSuitePublisher publisher;
    private RobotScenarioManagementService service;
    private final RobotPlan plan = new RobotPlan("1.0", "Cours", List.of());
    private final ProjectRobotCatalogSnapshot catalog = mock(ProjectRobotCatalogSnapshot.class);

    @BeforeEach
    void setUp() {
        repository = mock(RobotScenarioPersistenceRepository.class);
        TestProjectRepository projects = mock(TestProjectRepository.class);
        catalogs = mock(ProjectRobotCatalogService.class);
        plans = mock(RobotPlanParser.class);
        files = mock(RobotFileGenerator.class);
        publisher = mock(RobotSuitePublisher.class);
        when(projects.findById(PROJECT)).thenReturn(Optional.of(new TestProject(PROJECT, "edupilot", "EduPilot", null,
                "ANGULAR_SPRING", true, true, 3, 1, Instant.EPOCH, Instant.EPOCH)));
        when(catalogs.loadRequiredForGeneration(PROJECT)).thenReturn(catalog);
        when(catalog.configurationVersion()).thenReturn(3L);
        service = new RobotScenarioManagementService(repository, projects, catalogs, plans, files, publisher, new ObjectMapper());
    }

    @Test void disposableDraftCannotBeArchivedInsteadOfDeleted() {
        var scenario = scenario();
        when(repository.findScenario(PROJECT,scenario.id())).thenReturn(Optional.of(scenario));
        var policy=mock(com.scholarmba.ai.cleanup.DeletionService.class);service.setDeletion(policy);
        when(policy.options(any())).thenReturn(new com.scholarmba.ai.cleanup.DeletionService.Options("Test","stamp",true,List.of(),false));
        assertThatThrownBy(()->service.archive(PROJECT,scenario.id())).hasMessageContaining("supprimé définitivement");
        verify(repository,never()).archiveScenario(any(),any());
    }
    @Test void archivedLegacyScenarioCannotPublishEvenIfAlreadyPublished() {
        var scenario=scenario();
        doThrow(new com.scholarmba.ai.robot.preview.PreviewException(409,"SCENARIO_ARCHIVED"))
                .when(repository).requireActiveScenario(PROJECT,scenario.id());
        assertThatThrownBy(()->service.publish(PROJECT,scenario.id(),UUID.randomUUID())).hasMessage("SCENARIO_ARCHIVED");
        verifyNoInteractions(publisher);
    }

    @Test
    void createsScenarioAndFirstDraftFromValidatedPlanOnly() {
        StoredRobotScenario scenario = scenario();
        when(repository.createScenario(any(), eq(PROJECT), eq("Cours"), isNull())).thenReturn(scenario);
        when(plans.parse("{\"plan\":true}")).thenReturn(plan);
        when(files.generate(plan, catalog)).thenReturn(new GeneratedRobotScenario("ignored.robot", "source"));
        when(repository.createNextVersion(any(), eq(scenario.id()), eq(PROJECT), eq("Description"), any(), eq("source"),
                eq(hash("source")), eq(3L))).thenReturn(version(scenario.id(), RobotScenarioVersionPublicationStatus.DRAFT, "source"));

        assertThat(service.create(PROJECT, " Cours ", "Description", "{\"plan\":true}")).isEqualTo(scenario);
        verify(repository).createNextVersion(any(), eq(scenario.id()), eq(PROJECT), eq("Description"), any(), eq("source"),
                eq(hash("source")), eq(3L));
    }

    @Test
    void refusesSourceFreeDraftPublicationBeforeGenerationOrVolumeAccess() {
        var v = new StoredRobotScenarioVersion(UUID.randomUUID(), UUID.randomUUID(), PROJECT, 1, "Description", "{}",
                null, null, 3, RobotScenarioVersionPublicationStatus.DRAFT, null, null, Instant.now());
        when(repository.findVersionById(PROJECT, v.id())).thenReturn(Optional.of(v));
        assertThatThrownBy(() -> service.publish(PROJECT, v.scenarioId(), v.id()))
                .isInstanceOf(RobotScenarioManagementException.class)
                .extracting(e -> ((RobotScenarioManagementException) e).code()).isEqualTo("SCENARIO_DRAFT_SOURCE_NOT_GENERATED");
        verifyNoInteractions(plans, files, publisher);
        verify(repository, never()).markPublished(any(), any(), any(), any());
    }

    @Test
    void publicationFailureNeverMarksVersionPublished() {
        StoredRobotScenarioVersion version = version(UUID.randomUUID(), RobotScenarioVersionPublicationStatus.DRAFT, "source");
        when(repository.findVersionById(PROJECT, version.id())).thenReturn(Optional.of(version));
        when(plans.parse(version.robotPlanJson())).thenReturn(plan);
        when(files.generate(plan, catalog)).thenReturn(new GeneratedRobotScenario("ignored.robot", "source"));
        doThrow(new RuntimeException("filesystem unavailable")).when(publisher).publish(any());

        assertThatThrownBy(() -> service.publish(PROJECT, version.scenarioId(), version.id()))
                .isInstanceOf(RobotScenarioManagementException.class)
                .extracting(e -> ((RobotScenarioManagementException) e).code()).isEqualTo("SCENARIO_PUBLICATION_FAILED");
        verify(repository, never()).markPublished(any(), any(), any(), any());
    }

    @Test
    void rejectsCrossScenarioVersionLookupAndStaleCatalog() {
        StoredRobotScenarioVersion version = version(UUID.randomUUID(), RobotScenarioVersionPublicationStatus.DRAFT, "source");
        when(repository.findVersionById(PROJECT, version.id())).thenReturn(Optional.of(version));
        assertThatThrownBy(() -> service.version(PROJECT, UUID.randomUUID(), version.id()))
                .isInstanceOf(RobotScenarioManagementException.class);
        when(repository.findScenario(PROJECT, version.scenarioId())).thenReturn(Optional.of(scenario(version.scenarioId())));
        when(catalog.configurationVersion()).thenReturn(4L);
        assertThatThrownBy(() -> service.createVersion(PROJECT, version.scenarioId(), version.id(), "D", "{}"))
                .isInstanceOf(RobotScenarioManagementException.class)
                .extracting(e -> ((RobotScenarioManagementException) e).code()).isEqualTo("SCENARIO_CATALOG_VERSION_STALE");
    }

    @Test
    void createsV2DraftFromPublishedV1WithDeliberatelyIncorrectButValidExpectedTitle() {
        StoredRobotScenario scenario = scenario();
        StoredRobotScenarioVersion v1 = version(scenario.id(), RobotScenarioVersionPublicationStatus.PUBLISHED, "v1 source");
        RobotPlan v2Plan = new RobotPlan("1.0", "Echec attendu", List.of());
        String planJson = "{\"schemaVersion\":\"1.0\",\"name\":\"Echec attendu\",\"steps\":[{\"keyword\":\"Aller a la page EduPilot\",\"arguments\":[\"/cours\"]},{\"keyword\":\"Verifier le titre de page\",\"arguments\":[\"Titre volontairement incorrect\"]}]}";
        StoredRobotScenarioVersion v2 = new StoredRobotScenarioVersion(UUID.randomUUID(), scenario.id(), PROJECT, 2,
                "Echec attendu", planJson, "v2 source", hash("v2 source"), 3L,
                RobotScenarioVersionPublicationStatus.DRAFT, null, null, Instant.EPOCH);
        when(repository.findScenario(PROJECT, scenario.id())).thenReturn(Optional.of(scenario));
        when(repository.findVersionById(PROJECT, v1.id())).thenReturn(Optional.of(v1));
        when(plans.parse(planJson)).thenReturn(v2Plan);
        when(files.generate(v2Plan, catalog)).thenReturn(new GeneratedRobotScenario("echec-attendu.robot", "v2 source"));
        when(repository.createNextVersion(any(), eq(scenario.id()), eq(PROJECT), eq("Echec attendu"), any(),
                eq("v2 source"), eq(hash("v2 source")), eq(3L))).thenReturn(v2);

        StoredRobotScenarioVersion created = service.createVersion(PROJECT, scenario.id(), v1.id(), "Echec attendu", planJson);

        assertThat(created.versionNumber()).isEqualTo(2);
        assertThat(created.publicationStatus()).isEqualTo(RobotScenarioVersionPublicationStatus.DRAFT);
        verify(publisher, never()).publish(any());
    }

    @Test
    void listsWithinProjectArchivesWithoutDeletingAndPublishesOnlyAfterFileSuccess() {
        StoredRobotScenario scenario = scenario();
        when(repository.listScenarios(PROJECT)).thenReturn(List.of(scenario));
        assertThat(service.list(PROJECT)).containsExactly(scenario);
        when(repository.findScenario(PROJECT, scenario.id())).thenReturn(Optional.of(scenario));
        when(repository.archiveScenario(PROJECT, scenario.id())).thenReturn(Optional.of(
                new StoredRobotScenario(scenario.id(), PROJECT, "Cours", RobotScenarioStatus.ARCHIVED, null, Instant.EPOCH, Instant.EPOCH)));
        var deletion = mock(com.scholarmba.ai.cleanup.DeletionService.class);
        service.setDeletion(deletion);
        when(deletion.options(any())).thenReturn(new com.scholarmba.ai.cleanup.DeletionService.Options("Test", "token", false, java.util.List.of("Validation"), true));
        assertThat(service.archive(PROJECT, scenario.id()).status()).isEqualTo(RobotScenarioStatus.ARCHIVED);

        StoredRobotScenarioVersion draft = version(scenario.id(), RobotScenarioVersionPublicationStatus.DRAFT, "source");
        when(repository.findVersionById(PROJECT, draft.id())).thenReturn(Optional.of(draft));
        when(plans.parse(draft.robotPlanJson())).thenReturn(plan);
        when(files.generate(plan, catalog)).thenReturn(new GeneratedRobotScenario("ignored.robot", "source"));
        when(publisher.publish(any())).thenReturn(new com.scholarmba.ai.robot.model.PublishedRobotSuite("scenario-x.robot", "a".repeat(64), 1));
        StoredRobotScenarioVersion published = new StoredRobotScenarioVersion(draft.id(), scenario.id(), PROJECT, 1,
                "Description", draft.robotPlanJson(), "source", hash("source"), 3,
                RobotScenarioVersionPublicationStatus.PUBLISHED, "scenario-x.robot", Instant.EPOCH, Instant.EPOCH);
        when(repository.markPublishedWhileActive(eq(PROJECT), eq(draft.id()), eq("scenario-x.robot"), any())).thenReturn(Optional.of(published));
        assertThat(service.publish(PROJECT, scenario.id(), draft.id()).publicationStatus())
                .isEqualTo(RobotScenarioVersionPublicationStatus.PUBLISHED);
    }

    private StoredRobotScenario scenario() { return scenario(UUID.randomUUID()); }
    private StoredRobotScenario scenario(UUID id) { return new StoredRobotScenario(id, PROJECT, "Cours", RobotScenarioStatus.ACTIVE, null, Instant.EPOCH, Instant.EPOCH); }
    private StoredRobotScenarioVersion version(UUID scenarioId, RobotScenarioVersionPublicationStatus status, String source) {
        return new StoredRobotScenarioVersion(UUID.randomUUID(), scenarioId, PROJECT, 1, "Description", "{\"schemaVersion\":\"1.0\"}", source,
                hash(source), 3, status, null, null, Instant.EPOCH);
    }
    private static String hash(String value) {
        try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new AssertionError(e); }
    }
}
