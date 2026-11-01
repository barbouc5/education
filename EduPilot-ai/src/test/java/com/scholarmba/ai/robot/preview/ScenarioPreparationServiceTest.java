package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.scenario.preparation.*;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.service.*;
import com.scholarmba.ai.robot.catalog.certification.CertificationRepository;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.Instant;
import java.util.*;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.*;
import static com.scholarmba.ai.robot.scenario.preparation.PreparationContracts.*;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.*;

class ScenarioPreparationServiceTest {
    final CurrentActorProvider actors = mock(CurrentActorProvider.class);
    final ProjectAuthorizationService permissions = mock(ProjectAuthorizationService.class);
    final ScenarioPreparationRepository repository = mock(ScenarioPreparationRepository.class);
    final RobotScenarioPersistenceRepository scenarios = mock(RobotScenarioPersistenceRepository.class);
    final PreviewValidationService validation = mock(PreviewValidationService.class);
    final CertificationRepository certifications = mock(CertificationRepository.class);
    final RobotFileGenerator generator = spy(new RobotFileGenerator(new RobotPlanValidator()));
    final DeterministicScenarioVerifier verifier = new DeterministicScenarioVerifier(actors, permissions, repository, scenarios, validation, CODEC);
    final ScenarioBusinessValidationService business = new ScenarioBusinessValidationService(verifier, repository, CODEC);
    final ScenarioSourcePreparationService sources = new ScenarioSourcePreparationService(verifier, repository, generator, certifications, CODEC);
    final UUID scenarioId = UUID.randomUUID(), versionId = UUID.randomUUID();
    PreviewEvidence evidence;
    StoredRobotScenario scenario;
    StoredRobotScenarioVersion version;
    Provenance provenance;
    String hash;
    @BeforeEach void setup() {
        evidence = evidence(); scenario = new StoredRobotScenario(scenarioId, PROJECT, "Nom", RobotScenarioStatus.ACTIVE, ACTOR.id(), Instant.EPOCH, Instant.EPOCH);
        version = new StoredRobotScenarioVersion(versionId, scenarioId, PROJECT, 1, "Description", CODEC.encode(ASSEMBLY.plan()), null, null, 1,
                RobotScenarioVersionPublicationStatus.DRAFT, null, null, Instant.EPOCH);
        provenance = new Provenance(versionId, PROJECT, evidence.id(), ACTOR, CODEC.encode(evidence), CODEC.hash(evidence), scenarioId, versionId,
                Instant.now(), CODEC.hash(evidence));
        when(actors.currentActor()).thenReturn(ACTOR);
        when(scenarios.findScenario(PROJECT, scenarioId)).thenReturn(Optional.of(scenario));
        when(scenarios.findVersionById(PROJECT, versionId)).thenReturn(Optional.of(version));
        when(repository.provenance(PROJECT, versionId)).thenReturn(Optional.of(provenance));
        when(validation.catalog(PROJECT)).thenReturn(CATALOG);
        when(certifications.findLatest(PROJECT, 1)).thenReturn(Optional.of(new CertificationRepository.StoredCertification(PROJECT, 1, "b".repeat(64),
                "nonce", "{}", Instant.now(), Instant.now().plusSeconds(900), "a".repeat(64))));
        hash = business.review(PROJECT, scenarioId, versionId).contentHash();
        clearInvocations(repository, scenarios, validation, actors, permissions);
    }
    BusinessValidation approve() { return business.validate(PROJECT, scenarioId, versionId, hash, "key"); }
    BusinessValidation stubApproval() {
        var a = approve(); when(repository.validation(PROJECT, versionId, a.id())).thenReturn(Optional.of(new ValidationRow(a, CODEC.hash(a)))); return a;
    }
    @Test void archivedScenarioRejectsBusinessValidationAndSourcePreparation() {
        var approval=stubApproval();
        when(scenarios.findScenario(PROJECT,scenarioId)).thenReturn(Optional.of(new StoredRobotScenario(
                scenarioId,PROJECT,scenario.businessName(),RobotScenarioStatus.ARCHIVED,ACTOR.id(),Instant.EPOCH,Instant.EPOCH)));
        clearInvocations(repository);
        assertThatThrownBy(this::approve).hasMessage("SCENARIO_ARCHIVED");
        assertThatThrownBy(()->sources.prepare(PROJECT,scenarioId,versionId,approval.id(),hash)).hasMessage("SCENARIO_ARCHIVED");
        verify(repository,never()).insertValidation(any(),any());
    }
    @Test void businessValidationPersistsActorAndIntegrityButDoesNotGenerateSource() {
        var approval = approve(); assertThat(approval.actor()).isEqualTo(ACTOR); assertThat(approval.contentHash()).isEqualTo(hash);
        verify(repository).insertValidation(approval, CODEC.hash(approval)); verifyNoInteractions(generator, certifications);
        verify(permissions).require(ACTOR, PROJECT, VALIDATE_SCENARIO);
    }
    @Test void matchingIdempotencyKeyReturnsExistingValidationWithoutInsert() {
        var a = approve(); when(repository.validationByKey(PROJECT, ACTOR, "key")).thenReturn(Optional.of(new ValidationRow(a, CODEC.hash(a))));
        clearInvocations(repository); assertThat(approve()).isEqualTo(a); verify(repository, never()).insertValidation(any(), any());
    }
    @Test void idempotencyConflict() {
        var a = approve(); var changed = new BusinessValidation(a.id(), PROJECT, scenarioId, versionId, hash, ACTOR, "key", "f".repeat(64), a.validatedAt());
        when(repository.validationByKey(PROJECT, ACTOR, "key")).thenReturn(Optional.of(new ValidationRow(changed, CODEC.hash(changed))));
        assertThatThrownBy(this::approve).hasMessage("BUSINESS_VALIDATION_IDEMPOTENCY_CONFLICT");
    }
    @Test void alteredValidationRejected() {
        var a = approve(); when(repository.validationByKey(PROJECT, ACTOR, "key")).thenReturn(Optional.of(new ValidationRow(a, "f".repeat(64))));
        assertThatThrownBy(this::approve).hasMessage("BUSINESS_VALIDATION_INTEGRITY_INVALID");
    }
    @Test void staleReviewCannotBeApproved() {
        assertThatThrownBy(() -> business.validate(PROJECT, scenarioId, versionId, "a".repeat(64), "key")).hasMessage("SCENARIO_REVIEW_STALE");
        verify(repository, never()).insertValidation(any(), any());
    }
    @Test void canonicalFingerprintChangesWithBusinessMetadata() {
        when(scenarios.findScenario(PROJECT, scenarioId)).thenReturn(Optional.of(new StoredRobotScenario(scenarioId, PROJECT, "Changed", scenario.status(), ACTOR.id(), Instant.EPOCH, Instant.EPOCH)));
        assertThatThrownBy(this::approve).hasMessage("SCENARIO_REVIEW_STALE");
    }
    @Test void legacyDraftRejected() {
        when(repository.provenance(PROJECT, versionId)).thenReturn(Optional.empty()); assertThatThrownBy(this::approve).hasMessage("DETERMINISTIC_PROVENANCE_REQUIRED");
    }
    @Test void publishedVersionRejected() {
        when(scenarios.findVersionById(PROJECT, versionId)).thenReturn(Optional.of(new StoredRobotScenarioVersion(versionId, scenarioId, PROJECT, 1,
                "Description", version.robotPlanJson(), "source", "a".repeat(64), 1, RobotScenarioVersionPublicationStatus.PUBLISHED, "suite.robot", Instant.now(), Instant.EPOCH)));
        assertThatThrownBy(this::approve).hasMessage("SCENARIO_VERSION_NOT_DRAFT");
    }
    @Test void wrongScenarioRejected() {
        when(scenarios.findVersionById(PROJECT, versionId)).thenReturn(Optional.of(new StoredRobotScenarioVersion(versionId, UUID.randomUUID(), PROJECT, 1,
                "Description", version.robotPlanJson(), null, null, 1, RobotScenarioVersionPublicationStatus.DRAFT, null, null, Instant.EPOCH)));
        assertThatThrownBy(this::approve).hasMessage("SCENARIO_VERSION_NOT_FOUND");
    }
    @Test void planTamperingRejected() {
        when(scenarios.findVersionById(PROJECT, versionId)).thenReturn(Optional.of(new StoredRobotScenarioVersion(versionId, scenarioId, PROJECT, 1,
                "Description", CODEC.encode(new com.scholarmba.ai.robot.model.RobotPlan("1.0", "Changed", ASSEMBLY.plan().steps())), null, null, 1,
                RobotScenarioVersionPublicationStatus.DRAFT, null, null, Instant.EPOCH)));
        assertThatThrownBy(this::approve).hasMessage("SCENARIO_PLAN_INTEGRITY_INVALID");
    }
    @Test void provenanceTamperingRejected() {
        when(repository.provenance(PROJECT, versionId)).thenReturn(Optional.of(new Provenance(versionId, PROJECT, evidence.id(), ACTOR, provenance.evidenceJson(),
                "f".repeat(64), scenarioId, versionId, Instant.now(), provenance.previewHash())));
        assertThatThrownBy(this::approve).hasMessage("SCENARIO_PROVENANCE_INTEGRITY_INVALID");
    }
    @Test void freshSnapshotChecksDelegatedWithoutUsingObjectIdentity() {
        approve(); verify(validation).validate(eq(evidence), eq(CATALOG));
    }
    @Test void noValidationNoSource() {
        assertThatThrownBy(() -> sources.prepare(PROJECT, scenarioId, versionId, UUID.randomUUID(), hash)).hasMessage("BUSINESS_VALIDATION_REQUIRED");
        verifyNoInteractions(generator); verify(repository, never()).attachSource(any(), any(), any(), any());
    }
    @Test void validSourcePreparationUsesExactUtf8AndStoresMetadataTogether() {
        var a = stubApproval(); var p = sources.prepare(PROJECT, scenarioId, versionId, a.id(), hash);
        var generated = new RobotFileGenerator(new RobotPlanValidator()).generate(ASSEMBLY.plan(), CATALOG).robotSource();
        assertThat(p.sourceSha256()).isEqualTo(ScenarioSourcePreparationService.sha256(generated.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        verify(repository).attachSource(PROJECT, versionId, generated, p.sourceSha256()); verify(repository).insertPreparation(p, CODEC.hash(p));
        verify(permissions).require(ACTOR, PROJECT, PREPARE_ROBOT_SOURCE);
        assertThat(p.generatorVersion()).isEqualTo(ScenarioSourcePreparationService.GENERATOR_VERSION);
    }
    BusinessValidation persistedApproval() {
        var approval = new BusinessValidation(UUID.randomUUID(), PROJECT, scenarioId, versionId, hash, ACTOR,
                "persisted-key", CODEC.hash(Map.of("projectId", PROJECT, "scenarioId", scenarioId, "versionId", versionId,
                        "actor", ACTOR, "contentHash", hash)), Instant.EPOCH);
        when(repository.validation(PROJECT, versionId, approval.id()))
                .thenReturn(Optional.of(new ValidationRow(approval, CODEC.hash(approval))));
        return approval;
    }
    @Test void aReloadedSessionPreparesFromPersistedApprovalWithoutCreatingAnotherValidation() {
        var approval = persistedApproval();
        var reloaded = new ScenarioSourcePreparationService(verifier, repository, generator, certifications, CODEC);
        var receipt = reloaded.prepare(PROJECT, scenarioId, versionId, approval.id(), hash);
        assertThat(receipt.validationId()).isEqualTo(approval.id());
        assertThat(receipt.contentHash()).isEqualTo(hash);
        verify(repository, never()).insertValidation(any(), any());
        verify(repository, never()).validationByKey(any(), any(), any());
        verify(repository).insertPreparation(receipt, CODEC.hash(receipt));
    }
    @ParameterizedTest @ValueSource(strings = {"project", "scenario", "version", "content"})
    void persistedApprovalMustMatchTheEntireCurrentContentScope(String mismatch) {
        var original = persistedApproval();
        var other = new BusinessValidation(original.id(), mismatch.equals("project") ? UUID.randomUUID() : PROJECT,
                mismatch.equals("scenario") ? UUID.randomUUID() : scenarioId,
                mismatch.equals("version") ? UUID.randomUUID() : versionId,
                mismatch.equals("content") ? "0".repeat(64) : hash,
                ACTOR, original.idempotencyKey(), original.requestHash(), original.validatedAt());
        when(repository.validation(PROJECT, versionId, original.id()))
                .thenReturn(Optional.of(new ValidationRow(other, CODEC.hash(other))));
        assertThatThrownBy(() -> sources.prepare(PROJECT, scenarioId, versionId, original.id(), hash))
                .hasMessage("BUSINESS_VALIDATION_STALE");
        verifyNoInteractions(generator);
        verify(repository, never()).attachSource(any(), any(), any(), any());
        verify(repository, never()).insertValidation(any(), any());
    }
    @Test void changedExpectedContentCannotPrepareFromPersistedApproval() {
        var approval = persistedApproval();
        assertThatThrownBy(() -> sources.prepare(PROJECT, scenarioId, versionId, approval.id(), "0".repeat(64)))
                .hasMessage("SCENARIO_REVIEW_STALE");
        verifyNoInteractions(generator);
        verify(repository, never()).attachSource(any(), any(), any(), any());
    }
    @Test void repeatedPreparationWithThePersistedApprovalReturnsTheSameReceiptWithoutWrites() {
        var approval = persistedApproval();
        var first = sources.prepare(PROJECT, scenarioId, versionId, approval.id(), hash);
        var source = new RobotFileGenerator(new RobotPlanValidator()).generate(ASSEMBLY.plan(), CATALOG).robotSource();
        when(repository.preparation(PROJECT, versionId, hash)).thenReturn(Optional.of(new PreparationRow(first, CODEC.hash(first))));
        when(scenarios.findVersionById(PROJECT, versionId)).thenReturn(Optional.of(new StoredRobotScenarioVersion(
                version.id(), version.scenarioId(), version.projectId(), version.versionNumber(), version.businessDescription(),
                version.robotPlanJson(), source, first.sourceSha256(), version.catalogConfigurationVersion(),
                version.publicationStatus(), null, null, version.createdAt())));
        clearInvocations(repository);
        var repeated = new ScenarioSourcePreparationService(verifier, repository, generator, certifications, CODEC)
                .prepare(PROJECT, scenarioId, versionId, approval.id(), hash);
        assertThat(repeated).isEqualTo(first);
        verify(repository, never()).attachSource(any(), any(), any(), any());
        verify(repository, never()).insertPreparation(any(), any());
        verify(repository, never()).insertValidation(any(), any());
    }
    @Test void unicodeHashIsOnBytesWithoutJsonQuotingOrNewlineNormalization() {
        byte[] bytes = "\u00e9\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(bytes).hasSize(4);
        assertThat(ScenarioSourcePreparationService.sha256(bytes)).isNotEqualTo(CODEC.hash("\u00e9\r\n"));
        assertThat(ScenarioSourcePreparationService.sha256(bytes)).isNotEqualTo(ScenarioSourcePreparationService.sha256("\u00e9\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    @Test void alteredApprovalCannotPrepareSource() {
        var a = stubApproval(); when(repository.validation(PROJECT, versionId, a.id())).thenReturn(Optional.of(new ValidationRow(a, "f".repeat(64))));
        assertThatThrownBy(() -> sources.prepare(PROJECT, scenarioId, versionId, a.id(), hash)).hasMessage("BUSINESS_VALIDATION_INTEGRITY_INVALID");
        verifyNoInteractions(generator); verify(repository, never()).attachSource(any(), any(), any(), any());
    }
    @Test void sourcePermissionIsSeparateFromBusinessValidation() {
        var a = stubApproval(); doThrow(new PreviewException(403, "PROJECT_PERMISSION_DENIED")).when(permissions).require(ACTOR, PROJECT, PREPARE_ROBOT_SOURCE);
        assertThatThrownBy(() -> sources.prepare(PROJECT, scenarioId, versionId, a.id(), hash)).hasMessage("PROJECT_PERMISSION_DENIED");
        verifyNoInteractions(generator); verify(repository, never()).attachSource(any(), any(), any(), any());
    }
    @ParameterizedTest @ValueSource(strings = {"CATALOG_CERTIFICATION_MISSING", "CATALOG_CERTIFICATION_EXPIRED"})
    void v4FailureStopsGeneration(String status) {
        var a = persistedApproval(); when(validation.catalog(PROJECT)).thenThrow(new ProjectRobotCatalogUnavailableException("unavailable", status));
        assertThatThrownBy(() -> sources.prepare(PROJECT, scenarioId, versionId, a.id(), hash)).isInstanceOf(ProjectRobotCatalogUnavailableException.class);
        verifyNoInteractions(generator); verify(repository, never()).attachSource(any(), any(), any(), any());
    }
    @Test void permissionsCheckedBeforeAnyDatabaseLock() {
        doThrow(new PreviewException(403, "PROJECT_PERMISSION_DENIED")).when(permissions).require(ACTOR, PROJECT, VALIDATE_SCENARIO);
        assertThatThrownBy(this::approve).hasMessage("PROJECT_PERMISSION_DENIED"); verifyNoInteractions(repository, scenarios, validation);
    }
    @Test void mockDisabledStopsWork() {
        when(actors.currentActor()).thenThrow(new PreviewException(503, "DRAFT_SECURITY_UNAVAILABLE"));
        assertThatThrownBy(this::approve).hasMessage("DRAFT_SECURITY_UNAVAILABLE"); verifyNoInteractions(repository, scenarios, validation);
    }
    @ParameterizedTest @ValueSource(strings = {"PREVIEW_VERSION_MISMATCH", "PREVIEW_PLAN_OR_TRACE_INVALID", "PREVIEW_CATALOG_CHANGED"})
    void reconstructionRefusalsPropagate(String code) {
        doThrow(new PreviewException(409, code)).when(validation).validate(any(), any()); assertThatThrownBy(this::approve).hasMessage(code);
        verify(repository, never()).insertValidation(any(), any());
    }
}
