package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotCatalogAdminWriteRepository;
import com.scholarmba.ai.robot.catalog.certification.*;
import com.scholarmba.ai.robot.catalog.project.*;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.scenario.preparation.*;
import com.scholarmba.ai.robot.scenario.provenance.ScenarioProvenanceService;
import com.scholarmba.ai.robot.scenario.publication.*;
import com.scholarmba.ai.robot.scenario.execution.ScenarioExecutionAdmissionService;
import com.scholarmba.ai.robot.service.*;
import com.scholarmba.ai.robot.specification.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.http.MediaType;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.*;
import static com.scholarmba.ai.robot.scenario.preparation.PreparationContracts.*;

/** Real service/crypto pipeline with in-memory persistence seams. No DB, Docker, Runner or LLM. */
class LogicalDesignWorkflowTest {
    final ProjectRobotCatalogSnapshot catalog = LogicalCatalogSnapshot.from(RobotTestFixtures.catalogSnapshot()).forMapping();
    final UUID project = catalog.projectId();
    final ActorIdentity actor = new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.AUTHENTICATED);
    final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    final PreviewCodec codec = new PreviewCodec(json);
    final DeterministicPreviewCodec mac = new DeterministicPreviewCodec(json, "design-v1", "design-proof-test-key-with-at-least-32-bytes");
    final ProjectAuthorizationService permissions = mock(ProjectAuthorizationService.class);
    final DesignCatalogService designs = mock(DesignCatalogService.class);
    final ProjectRobotCatalogService technical = mock(ProjectRobotCatalogService.class);
    final CertificationRepository certifications = mock(CertificationRepository.class);
    final TestProjectRepository projects = mock(TestProjectRepository.class);
    final RobotPlanPreviewRepository previews = mock(RobotPlanPreviewRepository.class);
    final DeterministicPreviewRepository writer = mock(DeterministicPreviewRepository.class);
    final RobotScenarioPersistenceRepository scenarios = mock(RobotScenarioPersistenceRepository.class);
    final ScenarioPreparationRepository preparation = mock(ScenarioPreparationRepository.class);
    final RobotCapabilityRegistry registry = new RobotCapabilityRegistry();
    final DeterministicScenarioMappingService mapper = new DeterministicScenarioMappingService(registry, new RobotPlanValidator());
    final DeterministicRobotPlanAssembler assembler = new DeterministicRobotPlanAssembler(registry, new RobotPlanValidator());
    final DeterministicPreviewSemanticValidator semantics = new DeterministicPreviewSemanticValidator(mapper, assembler, certifications, codec);
    final DeterministicPreviewProofVerifier proofs = new DeterministicPreviewProofVerifier(mac);
    PreviewValidationService validation;
    RobotPlanPreviewService authorization;
    DeterministicScenarioVerifier verifier;
    StoredPreview row;
    StoredRobotScenario scenario;
    StoredRobotScenarioVersion version;
    DeterministicPreviewEvidence evidence;

    @BeforeEach void setup() {
        var now = Instant.now();
        when(projects.findById(project)).thenReturn(Optional.of(new com.scholarmba.ai.project.model.TestProject(project, "test", "Test", null,
                "ANGULAR_SPRING", true, true, catalog.configurationVersion(), 1, now, now)));
        var locks = mock(RobotCatalogAdminWriteRepository.class);
        when(locks.lockProjectVersion(project)).thenReturn(Optional.of(catalog.configurationVersion()));
        when(designs.loadRequiredForDesign(project)).thenReturn(catalog);
        validation = new PreviewValidationService(locks, previews, projects, technical, new BusinessUnderstandingValidator(),
                new BusinessToRobotMappingService(registry), assembler, codec);
        validation.setDesignCatalogs(designs);
        authorization = new RobotPlanPreviewService(() -> actor, permissions, validation, previews, certifications, codec, Duration.ofMinutes(10));
        verifier = new DeterministicScenarioVerifier(() -> actor, permissions, preparation, scenarios, validation, codec, mac, proofs, semantics);
        doAnswer(c -> {
            evidence = c.getArgument(0);
            row = new StoredPreview(evidence.id(), project, actor.id(), actor.origin().name(), evidence.expiresAt(), c.getArgument(1), c.getArgument(2), null, null, null, null);
            return null;
        }).when(writer).insert(any(), anyString(), anyString());
        when(previews.lock(eq(project), any())).thenAnswer(c -> Optional.ofNullable(row));
        when(scenarios.createScenario(any(), eq(project), anyString(), eq(actor.id()))).thenAnswer(c -> {
            scenario = new StoredRobotScenario(c.getArgument(0), project, c.getArgument(2), RobotScenarioStatus.ACTIVE, actor.id(), now, now);
            return scenario;
        });
        when(scenarios.createNextVersion(any(), any(), eq(project), anyString(), anyString(), isNull(), isNull(), anyLong())).thenAnswer(c -> {
            version = new StoredRobotScenarioVersion(c.getArgument(0), c.getArgument(1), project, 1, c.getArgument(3), c.getArgument(4), null, null,
                    c.getArgument(7), RobotScenarioVersionPublicationStatus.DRAFT, null, null, now);
            return version;
        });
        doAnswer(c -> {
            row = new StoredPreview(row.id(), row.projectId(), row.actorId(), row.actorOrigin(), row.expiresAt(), row.evidence(), row.integrityHash(),
                    c.getArgument(2), c.getArgument(3), c.getArgument(4), Instant.now());
            return null;
        }).when(previews).consume(eq(project), any(), anyString(), any(), any());
        when(scenarios.findScenario(eq(project), any())).thenAnswer(c -> Optional.ofNullable(scenario));
        when(scenarios.findVersionById(eq(project), any())).thenAnswer(c -> Optional.ofNullable(version));
        when(scenarios.hasDeterministicProvenance(eq(project), any())).thenReturn(true);
        when(preparation.provenance(eq(project), any())).thenAnswer(c -> Optional.of(new Provenance(version.id(), project, row.id(), actor,
                row.evidence(), row.integrityHash(), row.scenarioId(), row.versionId(), row.consumedAt(), row.integrityHash(), row.expiresAt(), row.requestHash())));
    }
    MockMvc localDeterministicHttp() {
        var environment = new MockEnvironment().withProperty("edupilot.security.local-mock.enabled", "true");
        environment.setActiveProfiles("local");
        var previewService = new DeterministicPreviewService(authorization, validation, mapper, assembler,
                writer, mac, codec, Duration.ofMinutes(10));
        var draftService = new DeterministicDraftScenarioCreationService(authorization, validation, previews,
                writer, scenarios, proofs, semantics, codec);
        return MockMvcBuilders.standaloneSetup(new DeterministicPreviewController(previewService),
                        new DeterministicDraftScenarioController(draftService))
                .setControllerAdvice(new DeterministicPreviewExceptionHandler(), new DeterministicDraftScenarioExceptionHandler())
                .addFilter(new AdminMutationFilter("", environment)).build();
    }

    DeterministicPreviewRequest shellRequest() {
        return new DeterministicPreviewRequest("Vérifier le shell", "Contrôle métier", List.of(
                new DeterministicPreviewRequest.Step(BusinessCapabilityType.SHELL_VERIFICATION, Map.of())));
    }

    MockMvc simulatedBusinessHttp(String allowedPermissions, boolean allowedProject) {
        var environment = new MockEnvironment()
                .withProperty("edupilot.security.local-mock.enabled", "true")
                .withProperty("edupilot.security.local-mock.actor-id", actor.id().toString())
                .withProperty("edupilot.security.local-mock.projects", (allowedProject ? project : UUID.randomUUID()).toString())
                .withProperty("edupilot.security.local-mock.permissions", allowedPermissions);
        environment.setActiveProfiles("local");
        var security = new LocalDraftSecurity(environment);
        var businessVerifier = new DeterministicScenarioVerifier(security, security, preparation, scenarios,
                validation, codec, mac, proofs, semantics);
        return MockMvcBuilders.standaloneSetup(new ScenarioPreparationController(
                        new ScenarioBusinessValidationService(businessVerifier, preparation, codec),
                        mock(ScenarioSourcePreparationService.class)))
                .setControllerAdvice(new ScenarioPreparationExceptionHandler())
                .addFilter(new AdminMutationFilter("configured-test-token", environment)).build();
    }

    String businessPath() {
        return "/api/test-projects/" + project + "/scenarios/" + scenario.id()
                + "/versions/" + version.id() + "/business-validation";
    }

    @ParameterizedTest
    @ValueSource(strings = {"CATALOG_CERTIFICATION_MISSING", "CATALOG_CERTIFICATION_EXPIRED", "CATALOG_ATTESTATION_INVALID"})
    void simulatedBusinessApprovalNeedsNoAdminTokenOrV4(String technicalStatus) throws Exception {
        when(technical.loadRequiredForGeneration(project)).thenThrow(new ProjectRobotCatalogUnavailableException(
                "V4 unavailable", technicalStatus, catalog.configurationVersion()));
        createDraft();
        String originalEvidence = row.evidence();
        String originalMac = row.integrityHash();
        var http = simulatedBusinessHttp("PROJECT_ACCESS,CREATE_DRAFT,VALIDATE_SCENARIO", true);
        var review = http.perform(get(businessPath() + "/content")).andExpect(status().isOk())
                .andExpect(jsonPath("$.deterministicProvenance.schemaVersion").value(2))
                .andReturn().getResponse().getContentAsString();
        String contentHash = json.readTree(review).path("contentHash").asText();
        http.perform(post(businessPath()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("expectedContentHash", contentHash, "idempotencyKey", "local-approval"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.actor.origin").value("SIMULATED"));
        verify(preparation).insertValidation(any(), anyString());
        assertThat(row.evidence()).isEqualTo(originalEvidence);
        assertThat(row.integrityHash()).isEqualTo(originalMac);
        assertThat(mac.verify(evidence, originalMac)).isTrue();
        verifyNoInteractions(technical, certifications);
    }

    @ParameterizedTest
    @CsvSource({"PROJECT_ACCESS,true", "VALIDATE_SCENARIO,true", "'PROJECT_ACCESS,VALIDATE_SCENARIO',false"})
    void simulatedBusinessApprovalRejectsMissingPermissionsAndUnauthorizedProject(String allowedPermissions,
            boolean allowedProject) throws Exception {
        createDraft();
        clearInvocations(preparation, scenarios, designs);
        simulatedBusinessHttp(allowedPermissions, allowedProject)
                .perform(post(businessPath()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("expectedContentHash", "a".repeat(64), "idempotencyKey", "denied"))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PROJECT_PERMISSION_DENIED"));
        verifyNoInteractions(preparation, scenarios, designs, technical, certifications);
    }

    @ParameterizedTest
    @ValueSource(strings = {"hmac", "snapshot", "review-hash"})
    void simulatedBusinessApprovalStillRejectsTamperingAndStaleContent(String change) throws Exception {
        createDraft();
        var business = new ScenarioBusinessValidationService(verifier, preparation, codec);
        String contentHash = business.review(project, scenario.id(), version.id()).contentHash();
        if (change.equals("hmac")) {
            row = new StoredPreview(row.id(), row.projectId(), row.actorId(), row.actorOrigin(), row.expiresAt(),
                    row.evidence(), "0".repeat(64), row.requestHash(), row.scenarioId(), row.versionId(), row.consumedAt());
        } else if (change.equals("snapshot")) {
            when(designs.loadRequiredForDesign(project)).thenReturn(new ProjectRobotCatalogSnapshot(project,
                    catalog.configurationVersion() + 1, catalog.profile(), catalog.resources(), catalog.keywords()));
        } else {
            contentHash = "0".repeat(64);
        }
        String expectedCode = switch (change) {
            case "hmac" -> "DETERMINISTIC_PREVIEW_INTEGRITY_INVALID";
            case "snapshot" -> "DETERMINISTIC_PREVIEW_VERSION_OR_CATALOG_MISMATCH";
            default -> "SCENARIO_REVIEW_STALE";
        };
        simulatedBusinessHttp("PROJECT_ACCESS,VALIDATE_SCENARIO", true)
                .perform(post(businessPath()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("expectedContentHash", contentHash, "idempotencyKey", "invalid"))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(expectedCode));
        verify(preparation, never()).insertValidation(any(), anyString());
        verifyNoInteractions(technical, certifications);
    }

    @Test void localHttpPreviewAndDraftNeedNoAdminTokenAndKeepAuthenticatedDesignProof() throws Exception {
        var http = localDeterministicHttp();
        http.perform(post("/api/test-projects/" + project + "/deterministic-previews")
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(shellRequest())))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.generationMode").value("DETERMINISTIC"));
        http.perform(post("/api/test-projects/" + project + "/scenarios/from-deterministic-preview")
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
                                new DeterministicDraftRequest(row.id(), "Vérifier le shell", "Contrôle métier"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.publicationStatus").value("DRAFT"));
        assertThat(evidence.schemaVersion()).isEqualTo(2);
        assertThat(mac.verify(evidence, row.integrityHash())).isTrue();
        verify(permissions, times(2)).require(actor, project, PROJECT_ACCESS);
        verify(permissions, times(2)).require(actor, project, CREATE_DRAFT);
        verifyNoInteractions(technical, certifications);
    }

    @ParameterizedTest
    @CsvSource({"PROJECT_ACCESS,preview", "CREATE_DRAFT,preview", "PROJECT_ACCESS,draft", "CREATE_DRAFT,draft"})
    void localHttpExemptionCannotBypassBusinessPermissions(String permission, String operation) throws Exception {
        doThrow(new PreviewException(403, "PROJECT_PERMISSION_DENIED")).when(permissions)
                .require(actor, project, ProjectAuthorizationService.Permission.valueOf(permission));
        boolean preview = operation.equals("preview");
        Object request = preview ? shellRequest() : new DeterministicDraftRequest(UUID.randomUUID(), "Test", "Description");
        localDeterministicHttp().perform(post("/api/test-projects/" + project
                        + (preview ? "/deterministic-previews" : "/scenarios/from-deterministic-preview"))
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(request)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PROJECT_PERMISSION_DENIED"));
        verifyNoInteractions(designs, writer, previews, scenarios, technical, certifications);
    }

    void createDraft() {
        var options = new DeterministicCapabilityDiscoveryService(() -> actor, permissions, designs, registry, new RobotPlanValidator()).available(project);
        assertThat(options.capabilities()).hasSize(3);
        var preview = new DeterministicPreviewService(authorization, validation, mapper, assembler, writer, mac, codec, Duration.ofMinutes(10))
                .create(project, new DeterministicPreviewRequest("Vérifier le shell", "Contrôle métier", List.of(
                        new DeterministicPreviewRequest.Step(BusinessCapabilityType.SHELL_VERIFICATION, Map.of()))));
        var drafts = new DeterministicDraftScenarioCreationService(authorization, validation, previews, writer, scenarios, proofs, semantics, codec);
        var command = new DeterministicDraftRequest(preview.previewId(), "Vérifier le shell", "Contrôle métier");
        var receipt = drafts.create(project, command);
        assertThat(drafts.create(project, command)).isEqualTo(receipt);
        assertThat(version.publicationStatus()).isEqualTo(RobotScenarioVersionPublicationStatus.DRAFT);
        assertThat(version.robotSource()).isNull();
    }
    @ParameterizedTest @ValueSource(strings = {"CATALOG_CERTIFICATION_MISSING", "CATALOG_CERTIFICATION_EXPIRED", "CATALOG_ATTESTATION_INVALID"})
    void completeDesignAndBusinessApprovalNeedNoAttestation(String status) {
        when(technical.loadRequiredForGeneration(project)).thenThrow(new ProjectRobotCatalogUnavailableException("V4 indisponible", status, catalog.configurationVersion()));
        createDraft();
        var business = new ScenarioBusinessValidationService(verifier, preparation, codec);
        var review = business.review(project, scenario.id(), version.id());
        var approval = business.validate(project, scenario.id(), version.id(), review.contentHash(), "approval-key");
        assertThat(approval.contentHash()).isEqualTo(review.contentHash());
        verify(preparation).insertValidation(eq(approval), eq(codec.hash(approval)));
        var archive = new ScenarioProvenanceService(() -> actor, permissions, projects, scenarios, preparation, codec, mac, proofs)
                .read(project, scenario.id(), version.id());
        assertThat(archive.robotPlanAssembly()).isEqualTo(evidence.assembly());
        assertThat(evidence.schemaVersion()).isEqualTo(2);
        assertThat(evidence.certificationAttestationHash()).isNull();
        verifyNoInteractions(technical, certifications);
        verify(permissions).require(actor, project, VALIDATE_SCENARIO);
        // The very same new DRAFT remains blocked at the strict technical gate.
        assertThatThrownBy(() -> verifier.verify(project, scenario.id(), version.id())).isInstanceOf(ProjectRobotCatalogUnavailableException.class);
    }
    @Test void technicalPreparationAndPublicationAndExecutionRetainStrictAdmission() {
        createDraft();
        when(technical.loadRequiredForGeneration(project)).thenThrow(new ProjectRobotCatalogUnavailableException("Expirée", "CATALOG_CERTIFICATION_EXPIRED", catalog.configurationVersion()));
        var generator = mock(RobotFileGenerator.class);
        var source = new ScenarioSourcePreparationService(verifier, preparation, generator, certifications, codec);
        assertThatThrownBy(() -> source.prepare(project, scenario.id(), version.id(), UUID.randomUUID(), "a".repeat(64)))
                .isInstanceOf(ProjectRobotCatalogUnavailableException.class);
        var publication = new ScenarioPublicationService(verifier, preparation, mock(ScenarioPublicationRepository.class), scenarios,
                generator, mock(RobotSuiteStorage.class), codec, new MemoryTransactions());
        assertThatThrownBy(() -> publication.publish(project, scenario.id(), version.id())).isInstanceOf(ProjectRobotCatalogUnavailableException.class);
        version = new StoredRobotScenarioVersion(version.id(), scenario.id(), project, 1, version.businessDescription(), version.robotPlanJson(), "source", "a".repeat(64),
                version.catalogConfigurationVersion(), RobotScenarioVersionPublicationStatus.PUBLISHED, "suite.robot", Instant.now(), version.createdAt());
        var admission = new ScenarioExecutionAdmissionService(verifier, preparation, mock(ScenarioPublicationRepository.class), mock(RobotSuiteStorage.class), codec, new CertificationProperties(), certifications);
        assertThatThrownBy(() -> admission.admit(project, scenario.id(), version.id())).isInstanceOf(ProjectRobotCatalogUnavailableException.class);
        verifyNoInteractions(generator, certifications);
    }
    @Test void aFreshCompatibleTechnicalCatalogAcceptsTheOriginalDesignProof() {
        createDraft();
        var original = row.evidence();
        var r = catalog.resources().getFirst();
        var certified = new ProjectRobotCatalogSnapshot(project, catalog.configurationVersion(),
                new ProjectRobotProfile(project, catalog.profile().catalogVersion(), catalog.profile().testSetupKeyword(), catalog.profile().testTeardownKeyword(), true, true),
                List.of(new ProjectRobotResource(r.id(), r.technicalKey(), r.displayName(), r.relativePath(), "a".repeat(64), r.importOrder())), catalog.keywords());
        when(technical.loadRequiredForGeneration(project)).thenReturn(certified); // Strict gate covered separately with real Ed25519 tests.
        assertThat(verifier.verify(project, scenario.id(), version.id()).catalog()).isEqualTo(certified);
        assertThat(row.evidence()).isEqualTo(original);
        assertThat(mac.verify(evidence, row.integrityHash())).isTrue();
        verifyNoInteractions(certifications);
    }
    @Test void changedLogicalRevisionBlocksApprovalButNotArchiveReading() {
        createDraft();
        when(designs.loadRequiredForDesign(project)).thenThrow(new ProjectRobotCatalogUnavailableException("Obsolète", "CATALOG_VALIDATION_OBSOLETE", 2L));
        assertThatThrownBy(() -> new ScenarioBusinessValidationService(verifier, preparation, codec).review(project, scenario.id(), version.id()))
                .isInstanceOf(ProjectRobotCatalogUnavailableException.class);
        assertThat(new ScenarioProvenanceService(() -> actor, permissions, projects, scenarios, preparation, codec, mac, proofs)
                .read(project, scenario.id(), version.id()).generationMode()).isEqualTo("DETERMINISTIC");
    }
    @Test void theSameLogicalProofCanBeApprovedPreparedPublishedAndAdmittedAfterExplicitCertification() {
        createDraft();
        String originalProof = row.evidence(), originalMac = row.integrityHash();
        var r = catalog.resources().getFirst();
        var certified = new ProjectRobotCatalogSnapshot(project, catalog.configurationVersion(),
                new ProjectRobotProfile(project, catalog.profile().catalogVersion(), catalog.profile().testSetupKeyword(), catalog.profile().testTeardownKeyword(), true, true),
                List.of(new ProjectRobotResource(r.id(), r.technicalKey(), r.displayName(), r.relativePath(), "a".repeat(64), r.importOrder())), catalog.keywords());
        when(technical.loadRequiredForGeneration(project)).thenReturn(certified);
        var certification = new CertificationRepository.StoredCertification(project, catalog.configurationVersion(), "b".repeat(64), "nonce", "{}",
                Instant.now(), Instant.now().plusSeconds(900), "c".repeat(64));
        when(certifications.findLatest(project, catalog.configurationVersion())).thenReturn(Optional.of(certification));
        when(certifications.containsAttestation(project, catalog.configurationVersion(), certification.attestationHash())).thenReturn(true);
        var approvalRow = new java.util.concurrent.atomic.AtomicReference<ValidationRow>();
        doAnswer(c -> { approvalRow.set(new ValidationRow(c.getArgument(0), c.getArgument(1))); return null; }).when(preparation).insertValidation(any(), anyString());
        when(preparation.validation(eq(project), any(), any())).thenAnswer(c -> Optional.ofNullable(approvalRow.get()));
        var business = new ScenarioBusinessValidationService(verifier, preparation, codec);
        var review = business.review(project, scenario.id(), version.id());
        var approval = business.validate(project, scenario.id(), version.id(), review.contentHash(), "approval");
        var preparedRow = new java.util.concurrent.atomic.AtomicReference<PreparationRow>();
        doAnswer(c -> { preparedRow.set(new PreparationRow(c.getArgument(0), c.getArgument(1))); return null; }).when(preparation).insertPreparation(any(), anyString());
        when(preparation.preparation(eq(project), any())).thenAnswer(c -> Optional.ofNullable(preparedRow.get()));
        doAnswer(c -> { version = new StoredRobotScenarioVersion(version.id(), scenario.id(), project, 1, version.businessDescription(), version.robotPlanJson(),
                c.getArgument(2), c.getArgument(3), version.catalogConfigurationVersion(), RobotScenarioVersionPublicationStatus.DRAFT, null, null, version.createdAt()); return null;
        }).when(preparation).attachSource(eq(project), any(), anyString(), anyString());
        var generator = new RobotFileGenerator(new RobotPlanValidator());
        var source = new ScenarioSourcePreparationService(verifier, preparation, generator, certifications, codec)
                .prepare(project, scenario.id(), version.id(), approval.id(), review.contentHash());
        assertThat(source.certificationHash()).isEqualTo(certification.attestationHash());
        var operations = mock(ScenarioPublicationRepository.class);
        var operation = new java.util.concurrent.atomic.AtomicReference<PublicationContracts.Operation>();
        when(operations.find(eq(project), any())).thenAnswer(c -> Optional.ofNullable(operation.get()));
        when(operations.insert(any())).thenAnswer(c -> { var op = new PublicationContracts.Operation(c.getArgument(0), PublicationContracts.State.RESERVED, null); operation.set(op); return op; });
        doAnswer(c -> { operation.set(new PublicationContracts.Operation(operation.get().reservation(), PublicationContracts.State.ARTIFACT_READY, null)); return null; }).when(operations).artifactReady(any());
        doAnswer(c -> { operation.set(new PublicationContracts.Operation(operation.get().reservation(), PublicationContracts.State.PUBLISHED, c.getArgument(1))); return null; }).when(operations).complete(any(), any());
        when(scenarios.markPublished(eq(project), any(), anyString(), any())).thenAnswer(c -> {
            version = new StoredRobotScenarioVersion(version.id(), scenario.id(), project, 1, version.businessDescription(), version.robotPlanJson(), version.robotSource(), version.robotSourceSha256(),
                    version.catalogConfigurationVersion(), RobotScenarioVersionPublicationStatus.PUBLISHED, c.getArgument(2), c.getArgument(3), version.createdAt()); return Optional.of(version);
        });
        var storage = mock(RobotSuiteStorage.class);
        when(storage.matchesPublishedContent(anyString(), anyString())).thenReturn(true);
        when(storage.publishStable(any())).thenAnswer(c -> { com.scholarmba.ai.robot.model.GeneratedRobotScenario artifact = c.getArgument(0);
            byte[] bytes = artifact.robotSource().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return new com.scholarmba.ai.robot.model.PublishedRobotSuite(artifact.fileName(), ScenarioSourcePreparationService.sha256(bytes), bytes.length);
        });
        var published = new ScenarioPublicationService(verifier, preparation, operations, scenarios, generator, storage, codec, new MemoryTransactions())
                .publish(project, scenario.id(), version.id());
        assertThat(published.publicationStatus()).isEqualTo(RobotScenarioVersionPublicationStatus.PUBLISHED);
        var settings = new CertificationProperties(); settings.setImageDigest("sha256:" + "b".repeat(64));
        var admission = new ScenarioExecutionAdmissionService(verifier, preparation, operations, storage, codec, settings, certifications)
                .admit(project, scenario.id(), version.id());
        assertThat(admission.resources().getFirst().sha256()).isEqualTo("a".repeat(64));
        assertThat(row.evidence()).isEqualTo(originalProof);
        assertThat(row.integrityHash()).isEqualTo(originalMac);
    }

    @Test void logicalChangeBetweenPreviewAndDraftNeverCreatesAScenario() {
        var changed = new ProjectRobotCatalogSnapshot(project, catalog.configurationVersion() + 1, catalog.profile(), catalog.resources(), catalog.keywords());
        when(designs.loadRequiredForDesign(project)).thenReturn(catalog, catalog, catalog, changed);
        assertThatThrownBy(this::createDraft).hasMessage("DETERMINISTIC_PREVIEW_VERSION_OR_CATALOG_MISMATCH");
        verify(scenarios, never()).createScenario(any(), any(), anyString(), any());
    }
    @Test void tamperedProofAndUnauthorizedApprovalNeverWriteValidation() {
        createDraft();
        var original = row;
        row = new StoredPreview(row.id(), row.projectId(), row.actorId(), row.actorOrigin(), row.expiresAt(),
                row.evidence().replace("Vérifier le shell", "Plan falsifié"), row.integrityHash(), row.requestHash(), row.scenarioId(), row.versionId(), row.consumedAt());
        var business = new ScenarioBusinessValidationService(verifier, preparation, codec);
        assertThatThrownBy(() -> business.review(project, scenario.id(), version.id())).hasMessage("DETERMINISTIC_PREVIEW_INTEGRITY_INVALID");
        row = original;
        doThrow(new PreviewException(403, "PROJECT_PERMISSION_DENIED")).when(permissions).require(actor, project, VALIDATE_SCENARIO);
        assertThatThrownBy(() -> business.validate(project, scenario.id(), version.id(), "a".repeat(64), "key")).hasMessage("PROJECT_PERMISSION_DENIED");
        verify(preparation, never()).insertValidation(any(), anyString());
    }
    static class MemoryTransactions extends org.springframework.transaction.support.AbstractPlatformTransactionManager {
        protected Object doGetTransaction() { return new Object(); }
        protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) { }
        protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status) { }
        protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus status) { }
    }

}
