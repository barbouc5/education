package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotCatalogAdminWriteRepository;
import com.scholarmba.ai.robot.catalog.project.*;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import com.scholarmba.ai.robot.specification.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.Instant;
import java.util.*;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DraftScenarioCreationServiceTest {
    final CurrentActorProvider actors = mock(CurrentActorProvider.class);
    final ProjectAuthorizationService permissions = mock(ProjectAuthorizationService.class);
    final RobotPlanPreviewRepository previews = mock(RobotPlanPreviewRepository.class);
    final RobotScenarioPersistenceRepository scenarios = mock(RobotScenarioPersistenceRepository.class);
    final RobotCatalogAdminWriteRepository locks = mock(RobotCatalogAdminWriteRepository.class);
    final TestProjectRepository projects = mock(TestProjectRepository.class);
    final ProjectRobotCatalogService catalogs = mock(ProjectRobotCatalogService.class);
    final PreviewValidationService validation = new PreviewValidationService(locks, previews, projects, catalogs,
            new BusinessUnderstandingValidator(), new BusinessToRobotMappingService(),
            new DeterministicRobotPlanAssembler(new RobotCapabilityRegistry(), new RobotPlanValidator()), CODEC);
    final DraftScenarioCreationService service = new DraftScenarioCreationService(actors, permissions, validation, previews, scenarios, CODEC);
    PreviewEvidence evidence;
    StoredRobotScenario scenario;
    StoredRobotScenarioVersion version;

    @BeforeEach void setup() {
        assertThat(ASSEMBLY.status()).isEqualTo(RobotPlanAssemblyStatus.ASSEMBLED);
        evidence = evidence();
        when(actors.currentActor()).thenReturn(ACTOR);
        when(locks.lockProjectVersion(PROJECT)).thenReturn(Optional.of(1L));
        when(projects.findById(PROJECT)).thenReturn(Optional.of(new TestProject(PROJECT, "test", "Test", null,
                "ANGULAR_SPRING", true, true, 1, 1, Instant.EPOCH, Instant.EPOCH)));
        when(catalogs.loadRequiredForGeneration(PROJECT)).thenReturn(CATALOG);
        stub(evidence);
        scenario = new StoredRobotScenario(UUID.randomUUID(), PROJECT, "Nom", RobotScenarioStatus.ACTIVE, ACTOR.id(), Instant.now(), Instant.now());
        version = new StoredRobotScenarioVersion(UUID.randomUUID(), scenario.id(), PROJECT, 1, "Description", CODEC.encode(ASSEMBLY.plan()),
                null, null, 1, RobotScenarioVersionPublicationStatus.DRAFT, null, null, Instant.now());
        when(scenarios.createScenario(any(), eq(PROJECT), anyString(), eq(ACTOR.id()))).thenReturn(scenario);
        when(scenarios.createNextVersion(any(), eq(scenario.id()), eq(PROJECT), anyString(), anyString(), isNull(), isNull(), eq(1L))).thenReturn(version);
    }
    void stub(PreviewEvidence e) { when(previews.lock(PROJECT, evidence.id())).thenReturn(Optional.of(stored(e))); }
    DraftScenarioCreationService.DraftReceipt create() { return service.create(PROJECT, evidence.id(), "Nom", "Description"); }
    void error(String code) { assertThatThrownBy(this::create).isInstanceOf(PreviewException.class).hasMessage(code); verifyNoInteractions(scenarios); }

    @Test void createsSourceFreeDraftAndConsumesAfterProvenanceInStableOrder() {
        assertThat(create().versionId()).isEqualTo(version.id());
        var order = inOrder(locks, previews, catalogs, scenarios);
        order.verify(locks).lockProjectVersion(PROJECT);
        order.verify(previews).lockResources(PROJECT);
        order.verify(previews).lock(PROJECT, evidence.id());
        order.verify(catalogs, times(2)).loadRequiredForGeneration(PROJECT);
        order.verify(scenarios).createScenario(any(), eq(PROJECT), eq("Nom"), eq(ACTOR.id()));
        order.verify(scenarios).createNextVersion(any(), eq(scenario.id()), eq(PROJECT), eq("Description"), eq(CODEC.encode(ASSEMBLY.plan())), isNull(), isNull(), eq(1L));
        order.verify(previews).provenance(eq(version.id()), eq(evidence), anyString(), eq(CODEC.hash(evidence)));
        order.verify(previews).consume(eq(PROJECT), eq(evidence.id()), anyString(), eq(scenario.id()), eq(version.id()));
    }
    @Test void missing() { when(previews.lock(PROJECT, evidence.id())).thenReturn(Optional.empty()); error("PREVIEW_NOT_FOUND"); }
    @Test void expired() { stub(change(evidence, "expiresAt", Instant.now().minusSeconds(1))); error("PREVIEW_EXPIRED"); }
    @Test void altered() {
        var s = stored(change(evidence, "businessRequest", "Altered"));
        when(previews.lock(PROJECT, evidence.id())).thenReturn(Optional.of(new StoredPreview(s.id(), s.projectId(), s.actorId(), s.actorOrigin(),
                s.expiresAt(), s.evidence(), CODEC.hash(evidence), null, null, null, null)));
        error("PREVIEW_INTEGRITY_INVALID");
    }
    @Test void anotherAuthor() { stub(change(evidence, "actor", new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.SIMULATED))); error("PREVIEW_ACTOR_MISMATCH"); }
    @Test void anotherProjectInEvidence() { stub(change(evidence, "projectId", UUID.randomUUID())); error("PREVIEW_INTEGRITY_INVALID"); }
    @Test void unauthorized() {
        doThrow(new PreviewException(403, "PROJECT_PERMISSION_DENIED")).when(permissions).require(any(), any(), any());
        error("PROJECT_PERMISSION_DENIED"); verifyNoInteractions(previews, catalogs, locks);
    }
    @Test void v4Invalid() {
        when(catalogs.loadRequiredForGeneration(PROJECT)).thenThrow(new ProjectRobotCatalogUnavailableException("invalid", "CATALOG_ATTESTATION_INVALID"));
        assertThatThrownBy(this::create).isInstanceOf(ProjectRobotCatalogUnavailableException.class); verifyNoInteractions(scenarios);
    }
    @Test void catalogFingerprintChanged() { stub(change(evidence, "catalogHash", "b".repeat(64))); error("PREVIEW_CATALOG_CHANGED"); }
    @ParameterizedTest @ValueSource(strings = {"registryVersion", "mappingRulesetVersion", "catalogConfigurationVersion"})
    void versionMismatch(String field) {
        var json = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
        var node = (com.fasterxml.jackson.databind.node.ObjectNode) json.valueToTree(ASSEMBLY);
        if (field.equals("catalogConfigurationVersion")) node.put(field, 9); else node.put(field, "obsolete");
        stub(change(evidence, "assembly", CODEC.decode(node.toString(), RobotPlanAssemblyResult.class))); error("PREVIEW_VERSION_MISMATCH");
    }
    @Test void invalidPlan() {
        var plan = new com.scholarmba.ai.robot.model.RobotPlan("1.0", "Changed", ASSEMBLY.plan().steps());
        stub(change(evidence, "assembly", new RobotPlanAssemblyResult(ASSEMBLY.status(), plan, PROJECT, 1,
                ASSEMBLY.registryVersion(), ASSEMBLY.mappingRulesetVersion(), ASSEMBLY.traces(), List.of())));
        error("PREVIEW_PLAN_OR_TRACE_INVALID");
    }
    @Test void forbiddenKeywordInPlan() {
        var plan = new com.scholarmba.ai.robot.model.RobotPlan("1.0", ASSEMBLY.plan().name(),
                List.of(new com.scholarmba.ai.robot.model.RobotStep("Run Process", List.of("bad"))));
        stub(change(evidence, "assembly", new RobotPlanAssemblyResult(ASSEMBLY.status(), plan, PROJECT, 1,
                ASSEMBLY.registryVersion(), ASSEMBLY.mappingRulesetVersion(), ASSEMBLY.traces(), List.of())));
        error("PREVIEW_PLAN_OR_TRACE_INVALID");
    }
    @Test void inactiveProject() {
        when(projects.findById(PROJECT)).thenReturn(Optional.of(new TestProject(PROJECT, "test", "Test", null,
                "ANGULAR_SPRING", false, true, 1, 1, Instant.EPOCH, Instant.EPOCH)));
        error("PROJECT_INACTIVE"); verifyNoInteractions(previews, catalogs);
    }
    @Test void unknownEvidenceFieldsRejected() {
        var s = stored(evidence);
        when(previews.lock(PROJECT, evidence.id())).thenReturn(Optional.of(new StoredPreview(s.id(), s.projectId(), s.actorId(), s.actorOrigin(),
                s.expiresAt(), s.evidence().replaceFirst("\\{", "{\"unknown\":true,"), s.integrityHash(), null, null, null, null)));
        error("PREVIEW_CONTENT_INVALID");
    }
    @Test void invalidTrace() {
        var t = ASSEMBLY.traces().getFirst();
        var trace = new RobotPlanStepTrace(0, 0, t.capabilityType(), t.keywordName(), "invented", t.assertionReferences());
        stub(change(evidence, "assembly", new RobotPlanAssemblyResult(ASSEMBLY.status(), ASSEMBLY.plan(), PROJECT, 1,
                ASSEMBLY.registryVersion(), ASSEMBLY.mappingRulesetVersion(), List.of(trace), List.of())));
        error("PREVIEW_PLAN_OR_TRACE_INVALID");
    }
    @Test void identicalRetryReturnsExistingEvenAfterExpiryWithoutRevalidationOrInsertion() {
        create();
        var hash = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(previews).consume(eq(PROJECT), eq(evidence.id()), hash.capture(), any(), any());
        var expired = change(evidence, "expiresAt", Instant.now().minusSeconds(1));
        var s = stored(expired);
        when(previews.lock(PROJECT, evidence.id())).thenReturn(Optional.of(new StoredPreview(s.id(), s.projectId(), s.actorId(), s.actorOrigin(),
                s.expiresAt(), s.evidence(), s.integrityHash(), hash.getValue(), scenario.id(), version.id(), Instant.now())));
        when(scenarios.findVersionById(PROJECT, version.id())).thenReturn(Optional.of(version));
        clearInvocations(catalogs, scenarios);
        assertThat(create().versionId()).isEqualTo(version.id());
        verifyNoInteractions(catalogs); verify(scenarios).findVersionById(PROJECT, version.id()); verifyNoMoreInteractions(scenarios);
    }
    @Test void differentRetryConflicts() {
        var s = stored(evidence);
        when(previews.lock(PROJECT, evidence.id())).thenReturn(Optional.of(new StoredPreview(s.id(), s.projectId(), s.actorId(), s.actorOrigin(),
                s.expiresAt(), s.evidence(), s.integrityHash(), "f".repeat(64), UUID.randomUUID(), UUID.randomUUID(), Instant.now())));
        error("PREVIEW_ALREADY_CONSUMED");
    }
    @Test void metadataValidatedForNonHttpCallers() { assertThatThrownBy(() -> service.create(PROJECT, evidence.id(), " ", "d")).hasMessage("INVALID_DRAFT_METADATA"); verifyNoInteractions(previews, scenarios); }
    @Test void onlyPersistenceAndDeterministicDependencies() {
        assertThat(Arrays.stream(DraftScenarioCreationService.class.getDeclaredFields()).map(f -> f.getType().getSimpleName()))
                .doesNotContain("OllamaClient", "RobotFileGenerator", "RobotSuitePublisher", "RobotExecutionService", "RobotCatalogCertificationService");
        assertThatThrownBy(() -> createFailure()).hasMessage("persistence failure");
    }
    void createFailure() { doThrow(new IllegalStateException("persistence failure")).when(previews).consume(any(), any(), any(), any(), any()); create(); }
}
