package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.scenario.publication.*;
import com.scholarmba.ai.robot.scenario.preparation.*;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.service.*;
import com.scholarmba.ai.robot.model.*;
import com.scholarmba.ai.robot.execution.config.RobotRunnerProperties;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.*;
import static com.scholarmba.ai.robot.scenario.preparation.PreparationContracts.*;
import static com.scholarmba.ai.robot.scenario.publication.PublicationContracts.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Real verifier/generator/publisher; repository doubles only. SQL rollback is tested separately on PostgreSQL. */
class ScenarioPublicationServiceTest {
    @TempDir Path storage;
    ScenarioPreparationServiceTest fixture;
    ScenarioPublicationRepository operations;
    ScenarioPublicationService service;
    RobotSuitePublisher publisher;
    AtomicReference<Operation> operation;
    StoredRobotScenarioVersion prepared;
    SourcePreparation preparation;
    PlatformTransactionManager manager = new AbstractPlatformTransactionManager() {
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object tx, TransactionDefinition definition) { }
        @Override protected void doCommit(DefaultTransactionStatus status) { }
        @Override protected void doRollback(DefaultTransactionStatus status) { }
    };
    @BeforeEach void setup() {
        fixture = new ScenarioPreparationServiceTest(); fixture.setup();
        var a = fixture.stubApproval();
        preparation = fixture.sources.prepare(PROJECT, fixture.scenarioId, fixture.versionId, a.id(), fixture.hash);
        var source = new RobotFileGenerator(new RobotPlanValidator()).generate(ASSEMBLY.plan(), CATALOG).robotSource();
        prepared = new StoredRobotScenarioVersion(fixture.versionId, fixture.scenarioId, PROJECT, 1, "Description", CODEC.encode(ASSEMBLY.plan()),
                source, preparation.sourceSha256(), 1, RobotScenarioVersionPublicationStatus.DRAFT, null, null, Instant.EPOCH);
        when(fixture.scenarios.findVersionById(PROJECT, fixture.versionId)).thenReturn(Optional.of(prepared));
        when(fixture.repository.preparation(PROJECT, fixture.versionId)).thenReturn(Optional.of(new PreparationRow(preparation, CODEC.hash(preparation))));
        operation = new AtomicReference<>(); operations = mock(ScenarioPublicationRepository.class);
        when(operations.find(PROJECT, fixture.versionId)).thenAnswer(i -> Optional.ofNullable(operation.get()));
        when(operations.insert(any())).thenAnswer(i -> { var op = new Operation(i.getArgument(0), State.RESERVED, null); operation.set(op); return op; });
        doAnswer(i -> { operation.set(new Operation(operation.get().reservation(), State.ARTIFACT_READY, null)); return null; }).when(operations).artifactReady(any());
        doAnswer(i -> { operation.set(new Operation(operation.get().reservation(), State.PUBLISHED, i.getArgument(1))); return null; }).when(operations).complete(any(), any());
        when(fixture.scenarios.markPublished(eq(PROJECT), eq(fixture.versionId), anyString(), any())).thenAnswer(i -> {
            var v = new StoredRobotScenarioVersion(prepared.id(), prepared.scenarioId(), PROJECT, 1, "Description", prepared.robotPlanJson(), prepared.robotSource(),
                    prepared.robotSourceSha256(), 1, RobotScenarioVersionPublicationStatus.PUBLISHED, i.getArgument(2), i.getArgument(3), Instant.EPOCH);
            when(fixture.scenarios.findVersionById(PROJECT, fixture.versionId)).thenReturn(Optional.of(v)); return Optional.of(v);
        });
        var properties = new RobotRunnerProperties(); properties.setTestsDirectory(storage);
        publisher = spy(new RobotSuitePublisher(properties)); service = service(fixture.verifier, publisher);
        clearInvocations(fixture.permissions, fixture.validation, fixture.repository, fixture.scenarios);
    }
    ScenarioPublicationService service(DeterministicScenarioVerifier verifier, RobotSuitePublisher physical) {
        return new ScenarioPublicationService(verifier, fixture.repository, operations, fixture.scenarios,
                new RobotFileGenerator(new RobotPlanValidator()), physical, CODEC, manager);
    }
    StoredRobotScenarioVersion publish() { return service.publish(PROJECT, fixture.scenarioId, fixture.versionId); }
    @Test void publishesAndReplaysTheExactResultWithoutRegenerationOrRecertification() throws Exception {
        doAnswer(i -> { assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); return i.callRealMethod(); }).when(publisher).publishStable(any());
        var result = publish(); var before = operation.get();
        assertThat(result.publicationStatus()).isEqualTo(RobotScenarioVersionPublicationStatus.PUBLISHED);
        assertThat(Files.readAllBytes(storage.resolve(result.publishedSuiteReference()))).isEqualTo(prepared.robotSource().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        clearInvocations(fixture.validation, fixture.permissions);
        assertThat(publish()).isEqualTo(result); assertThat(operation.get()).isEqualTo(before);
        verify(fixture.permissions).require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.PUBLISH_SCENARIO);
        verify(fixture.validation, never()).catalog(any()); verify(publisher, times(1)).publishStable(any());
    }
    @Test void archiveDuringPhysicalPublicationDoesNotCancelAdmittedOperation() {
        doAnswer(i -> {
            var result = i.callRealMethod();
            var original = fixture.scenarios.findScenario(PROJECT, fixture.scenarioId).orElseThrow();
            when(fixture.scenarios.findScenario(PROJECT, fixture.scenarioId)).thenReturn(Optional.of(
                    new StoredRobotScenario(original.id(), original.projectId(), original.businessName(), RobotScenarioStatus.ARCHIVED,
                            original.ownerUserId(), original.createdAt(), original.updatedAt())));
            return result;
        }).when(publisher).publishStable(any());
        assertThat(publish().publicationStatus()).isEqualTo(RobotScenarioVersionPublicationStatus.PUBLISHED);
    }
    @Test void archivedScenarioCannotStartOrReplayAPublicationCommand() {
        doThrow(new PreviewException(409,"SCENARIO_ARCHIVED")).when(fixture.scenarios).requireActiveScenario(PROJECT,fixture.scenarioId);
        assertThatThrownBy(this::publish).hasMessage("SCENARIO_ARCHIVED");
        verifyNoInteractions(publisher);assertThat(operation.get()).isNull();
    }
    @Test void failedWriteRetainsReservationAndCanBeResumed() {
        doThrow(new com.scholarmba.ai.robot.exception.RobotSuitePublicationException("crash")).when(publisher).publishStable(any());
        assertThatThrownBy(this::publish).hasMessage("PUBLICATION_RECOVERABLE");
        var r = operation.get().reservation(); assertThat(operation.get().state()).isEqualTo(State.RESERVED);
        verify(fixture.scenarios, never()).markPublished(any(), any(), any(), any());
        doCallRealMethod().when(publisher).publishStable(any()); publish();
        assertThat(operation.get().reservation()).isEqualTo(r);
    }
    @Test void crashAfterWriteKeepsArtifactUnpublishedAndResumes() {
        doAnswer(i -> { i.callRealMethod(); throw new com.scholarmba.ai.robot.exception.RobotSuitePublicationException("crash"); }).when(publisher).publishStable(any());
        assertThatThrownBy(this::publish).hasMessage("PUBLICATION_RECOVERABLE");
        assertThat(storage.resolve(operation.get().reservation().fileName())).exists();
        verify(fixture.scenarios, never()).markPublished(any(), any(), any(), any());
        doCallRealMethod().when(publisher).publishStable(any()); publish();
    }
    @Test void mismatchingFileDoesNotFinalize() throws Exception {
        Files.writeString(storage.resolve("scenario-" + fixture.versionId.toString().replace("-", "") + ".robot"), "different");
        assertThatThrownBy(this::publish).hasMessage("PUBLICATION_ARTIFACT_CONFLICT");
        assertThat(operation.get().state()).isEqualTo(State.RESERVED);
        verify(fixture.scenarios, never()).markPublished(any(), any(), any(), any());
    }
    @Test void mismatchingStorageReceiptDoesNotFinalize() {
        doReturn(new PublishedRobotSuite("other.robot", "f".repeat(64), 1)).when(publisher).publishStable(any());
        assertThatThrownBy(this::publish).hasMessage("PUBLICATION_ARTIFACT_CONFLICT");
        assertThat(operation.get().state()).isEqualTo(State.RESERVED);
        verify(fixture.scenarios, never()).markPublished(any(), any(), any(), any());
    }
    @Test void sourcePreparationIntegrityIsRequired() {
        when(fixture.repository.preparation(PROJECT, fixture.versionId)).thenReturn(Optional.of(new PreparationRow(preparation, "f".repeat(64))));
        assertThatThrownBy(this::publish).hasMessage("SOURCE_PREPARATION_INTEGRITY_INVALID"); assertThat(operation.get()).isNull();
    }
    @Test void missingSourceAuditRefusesPublication() {
        when(fixture.repository.preparation(PROJECT, fixture.versionId)).thenReturn(Optional.empty());
        assertThatThrownBy(this::publish).hasMessage("SOURCE_PREPARATION_REQUIRED"); verifyNoInteractions(publisher);
    }
    @Test void staleBusinessValidationRefusesPublication() {
        var p = preparation;
        when(fixture.repository.preparation(PROJECT, fixture.versionId)).thenReturn(Optional.of(row(new SourcePreparation(p.projectId(), p.scenarioId(), p.versionId(),
                p.validationId(), "f".repeat(64), p.actor(), p.requestHash(), p.sourceSha256(), p.sourceBytes(), p.generatorVersion(), p.certificationHash(), p.preparedAt()))));
        assertThatThrownBy(this::publish).hasMessage("BUSINESS_VALIDATION_STALE"); assertThat(operation.get()).isNull();
    }
    PreparationRow row(SourcePreparation p) { return new PreparationRow(p, CODEC.hash(p)); }
    @Test void unsupportedGeneratorVersionRefusesPublication() {
        var p = preparation;
        when(fixture.repository.preparation(PROJECT, fixture.versionId)).thenReturn(Optional.of(row(new SourcePreparation(p.projectId(), p.scenarioId(), p.versionId(),
                p.validationId(), p.contentHash(), p.actor(), p.requestHash(), p.sourceSha256(), p.sourceBytes(), "future", p.certificationHash(), p.preparedAt()))));
        assertThatThrownBy(this::publish).hasMessage("SCENARIO_SOURCE_INTEGRITY_INVALID");
    }
    @Test void permissionIsRequiredBeforeAnyReservationOrWrite() {
        doThrow(new PreviewException(403, "PROJECT_PERMISSION_DENIED")).when(fixture.permissions).require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.PUBLISH_SCENARIO);
        assertThatThrownBy(this::publish).hasMessage("PROJECT_PERMISSION_DENIED"); verifyNoInteractions(operations, publisher);
    }
    @Test void missingIdentityCannotReserve() {
        when(fixture.actors.currentActor()).thenThrow(new PreviewException(401, "DRAFT_SECURITY_UNAVAILABLE"));
        assertThatThrownBy(this::publish).hasMessage("DRAFT_SECURITY_UNAVAILABLE"); verifyNoInteractions(operations, publisher);
    }
    @Test void v4IsRecheckedBeforeFinalizationEvenAfterSuccessfulPhysicalWrite() {
        doAnswer(i -> { var result = i.callRealMethod(); when(fixture.validation.catalog(PROJECT)).thenThrow(new PreviewException(409, "V4_EXPIRED")); return result; })
                .when(publisher).publishStable(any());
        assertThatThrownBy(this::publish).hasMessage("V4_EXPIRED");
        assertThat(operation.get().state()).isEqualTo(State.RESERVED); verify(fixture.scenarios, never()).markPublished(any(), any(), any(), any());
    }
    @Test void differentActorCannotResumeReservedOrCompletedPublication() {
        doThrow(new com.scholarmba.ai.robot.exception.RobotSuitePublicationException("crash")).when(publisher).publishStable(any());
        assertThatThrownBy(this::publish).hasMessage("PUBLICATION_RECOVERABLE");
        when(fixture.actors.currentActor()).thenReturn(new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.SIMULATED));
        assertThatThrownBy(this::publish).hasMessage("PUBLICATION_IDEMPOTENCY_CONFLICT");
    }
    @Test void alteredStoredUtf8SourceCannotPublish() {
        when(fixture.scenarios.findVersionById(PROJECT, fixture.versionId)).thenReturn(Optional.of(new StoredRobotScenarioVersion(prepared.id(), prepared.scenarioId(), PROJECT,
                1, prepared.businessDescription(), prepared.robotPlanJson(), prepared.robotSource() + "changed", prepared.robotSourceSha256(), 1,
                RobotScenarioVersionPublicationStatus.DRAFT, null, null, Instant.EPOCH)));
        assertThatThrownBy(this::publish).hasMessage("SCENARIO_SOURCE_INTEGRITY_INVALID"); assertThat(operation.get()).isNull();
    }
    @Test void directCallerWithOuterTransactionIsRefusedBeforeFileIo() {
        var tx = new TransactionTemplate(manager);
        assertThatThrownBy(() -> tx.execute(s -> publish())).hasMessage("Publication must run outside a transaction");
        verifyNoInteractions(operations, publisher);
    }
    @Test void inspectionDoesNotResumePublication() {
        doThrow(new com.scholarmba.ai.robot.exception.RobotSuitePublicationException("crash")).when(publisher).publishStable(any());
        assertThatThrownBy(this::publish).hasMessage("PUBLICATION_RECOVERABLE"); clearInvocations(publisher);
        assertThat(service.inspect(PROJECT, fixture.scenarioId, fixture.versionId)).isEqualTo(operation.get()); verifyNoInteractions(publisher);
        assertThatThrownBy(() -> service.inspect(PROJECT, UUID.randomUUID(), fixture.versionId)).hasMessage("SCENARIO_VERSION_NOT_FOUND");
    }
    @Test void historicalRestRoutePublishesAndInspectionExposesStableOperation() throws Exception {
        when(fixture.scenarios.hasDeterministicProvenance(PROJECT, fixture.versionId)).thenReturn(true);
        var management = new com.scholarmba.ai.robot.scenario.service.RobotScenarioManagementService(fixture.scenarios, null, null, null, null, null, new com.fasterxml.jackson.databind.ObjectMapper());
        management.setDeterministicPublication(service);
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
                new com.scholarmba.ai.robot.scenario.controller.RobotScenarioManagementController(management), new ScenarioPublicationController(service))
                .setControllerAdvice(new com.scholarmba.ai.robot.scenario.controller.RobotScenarioManagementExceptionHandler(), new ScenarioPreparationExceptionHandler())
                .addFilters(new com.scholarmba.ai.project.security.AdminMutationFilter("test-token")).build();
        String url = "/api/test-projects/" + PROJECT + "/scenarios/" + fixture.scenarioId + "/versions/" + fixture.versionId;
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url + "/publish"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
        for (String field : List.of("robotSource", "robotPlan", "actor", "certificate")) {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url + "/publish")
                    .header("X-EduPilot-Admin-Token", "test-token").contentType("application/json").content("{\"" + field + "\":\"fake\"}"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        }
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url + "/publish")
                .header("X-EduPilot-Admin-Token", "test-token").header("X-Actor-Id", UUID.randomUUID()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url + "/publish").header("X-EduPilot-Admin-Token", "test-token"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.publicationStatus").value("PUBLISHED"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(url + "/publication-operation"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.state").value("PUBLISHED"));
    }
}
