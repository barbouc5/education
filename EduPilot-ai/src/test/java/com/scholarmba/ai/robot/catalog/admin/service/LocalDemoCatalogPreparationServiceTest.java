package com.scholarmba.ai.robot.catalog.admin.service;

import com.scholarmba.ai.robot.catalog.admin.dto.CatalogValidationResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.ProjectRobotCatalogAdminResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotProfileAdminResponse;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotProfile;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.certification.RobotCatalogCertificationService;
import com.scholarmba.ai.robot.catalog.certification.RobotCatalogPhysicalProofService;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LocalDemoCatalogPreparationServiceTest {
    private static final UUID PROJECT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final long VERSION = 11;
    private ProjectRobotCatalogAdminReadService read;
    private ProjectRobotCatalogValidationService validation;
    private ProjectRobotCatalogAdminService admin;
    private RobotCatalogCertificationService certification;
    private RobotCatalogPhysicalProofService physicalProof;
    private ProjectRobotCatalogService generationCatalog;
    private MockEnvironment environment;

    @BeforeEach
    void setup() {
        read = mock(ProjectRobotCatalogAdminReadService.class);
        validation = mock(ProjectRobotCatalogValidationService.class);
        admin = mock(ProjectRobotCatalogAdminService.class);
        certification = mock(RobotCatalogCertificationService.class);
        physicalProof = mock(RobotCatalogPhysicalProofService.class);
        generationCatalog = mock(ProjectRobotCatalogService.class);
        environment = new MockEnvironment();
        environment.setActiveProfiles("local");
    }

    @Test
    void alreadyEligibleCatalogIsStrictlyReadOnly() {
        when(read.load(PROJECT)).thenReturn(view(true, true));
        when(validation.validate(PROJECT)).thenReturn(valid());
        when(generationCatalog.loadRequiredForGeneration(PROJECT)).thenReturn(mock(ProjectRobotCatalogSnapshot.class));
        when(read.catalog(PROJECT)).thenReturn(catalog());

        var result = service().prepare(PROJECT);

        assertThat(result.status()).isEqualTo("READY");
        assertThat(result.alreadyReady()).isTrue();
        assertThat(result.steps()).extracting("status").containsOnly("ALREADY_VALID", "ALREADY_CERTIFIED", "ALREADY_ACTIVE");
        verify(admin, never()).validate(any(), any());
        verify(admin, never()).activate(any(), any());
        verify(certification, never()).certify(any(), anyLong());
        verify(physicalProof, never()).apply(any(), anyLong());
    }

    @Test
    void invalidLogicalConfigurationStopsBeforeRunnerAndDoesNotMutate() {
        when(read.load(PROJECT)).thenReturn(view(false, false));
        when(validation.validate(PROJECT)).thenReturn(new CatalogValidationResponse(PROJECT, VERSION, false,
                List.of(), List.of(), List.of("RESOURCE_PHYSICAL_EXISTENCE")));
        when(read.catalog(PROJECT)).thenReturn(catalog());

        var result = service().prepare(PROJECT);

        assertThat(result.status()).isEqualTo("BLOCKED");
        assertThat(result.blockedCode()).isEqualTo("CATALOG_VALIDATION_FAILED");
        verify(certification, never()).certify(any(), anyLong());
        verify(physicalProof, never()).apply(any(), anyLong());
        verify(admin, never()).activate(any(), any());
    }

    @Test
    void staleCertificationIsRenewedThenPromotedAndOnlyThenActivated() {
        when(read.load(PROJECT)).thenReturn(view(true, false), view(true, false));
        when(validation.validate(PROJECT)).thenReturn(valid());
        when(read.catalog(PROJECT)).thenReturn(catalog());
        when(generationCatalog.loadRequiredForGeneration(PROJECT))
                .thenThrow(new ProjectRobotCatalogUnavailableException("old V4 attestation"))
                .thenReturn(mock(ProjectRobotCatalogSnapshot.class));

        var result = service().prepare(PROJECT);

        assertThat(result.status()).isEqualTo("READY");
        assertThat(result.alreadyReady()).isFalse();
        var order = inOrder(certification, physicalProof, admin);
        order.verify(certification).certify(PROJECT, VERSION);
        order.verify(physicalProof).apply(PROJECT, VERSION);
        order.verify(admin).activate(PROJECT, new com.scholarmba.ai.robot.catalog.admin.dto.VersionedCatalogRequest(VERSION));
    }

    @Test
    void alreadyActiveCatalogWithInvalidPersistedAttestationRequestsFreshCertification() {
        when(read.load(PROJECT)).thenReturn(view(true, true), view(true, true));
        when(validation.validate(PROJECT)).thenReturn(valid());
        when(read.catalog(PROJECT)).thenReturn(catalog());
        when(generationCatalog.loadRequiredForGeneration(PROJECT))
                .thenThrow(new ProjectRobotCatalogUnavailableException(
                        "persisted attestation mismatch", "CATALOG_ATTESTATION_INVALID"))
                .thenReturn(mock(ProjectRobotCatalogSnapshot.class));

        var result = service().prepare(PROJECT);

        assertThat(result.status()).isEqualTo("READY");
        assertThat(result.steps()).extracting("status").contains("VERIFIED", "ALREADY_ACTIVE");
        var order = inOrder(generationCatalog, certification, physicalProof);
        order.verify(generationCatalog).loadRequiredForGeneration(PROJECT);
        order.verify(certification).certify(PROJECT, VERSION);
        order.verify(physicalProof).apply(PROJECT, VERSION);
        order.verify(generationCatalog).loadRequiredForGeneration(PROJECT);
        verify(admin, never()).activate(any(), any());
    }

    @Test
    void obsoleteValidationIsRevalidatedAtCurrentVersionBeforeCertificationAndActivation() {
        var old = view(true, true);
        var profile = old.profile();
        var obsolete = new ProjectRobotCatalogAdminView(PROJECT, VERSION, true,
                new AdminRobotProfile(PROJECT, profile.catalogVersion(), profile.testSetupKeyword(),
                        profile.testTeardownKeyword(), true, true, VERSION - 1,
                        profile.validatedAt(), profile.activatedAt()), List.of(), List.of());
        when(read.load(PROJECT)).thenReturn(obsolete, view(true, false));
        when(validation.validate(PROJECT)).thenReturn(valid());
        when(read.catalog(PROJECT)).thenReturn(catalog());
        when(generationCatalog.loadRequiredForGeneration(PROJECT))
                .thenThrow(new ProjectRobotCatalogUnavailableException(
                        "La validation ne correspond pas à la version courante", "CATALOG_VALIDATION_OBSOLETE", VERSION))
                .thenReturn(mock(ProjectRobotCatalogSnapshot.class));

        var result = service().prepare(PROJECT);

        assertThat(result.status()).isEqualTo("READY");
        assertThat(result.configurationVersion()).isEqualTo(VERSION);
        var request = new com.scholarmba.ai.robot.catalog.admin.dto.VersionedCatalogRequest(VERSION);
        var order = inOrder(admin, certification, physicalProof, generationCatalog);
        order.verify(generationCatalog).loadRequiredForGeneration(PROJECT);
        order.verify(admin).validate(PROJECT, request);
        order.verify(certification).certify(PROJECT, VERSION);
        order.verify(physicalProof).apply(PROJECT, VERSION);
        order.verify(admin).activate(PROJECT, request);
        order.verify(generationCatalog).loadRequiredForGeneration(PROJECT);
        org.mockito.Mockito.verifyNoMoreInteractions(admin, certification, physicalProof);
    }

    @Test
    void logicalRevalidationAfterActivationRequiresExplicitTechnicalReactivation() {
        var old = view(true, true);
        var profile = old.profile();
        var revalidated = new ProjectRobotCatalogAdminView(PROJECT, VERSION, true,
                new AdminRobotProfile(PROJECT, profile.catalogVersion(), profile.testSetupKeyword(),
                        profile.testTeardownKeyword(), true, true, VERSION,
                        profile.validatedAt().plusSeconds(1), profile.activatedAt()), List.of(), List.of());
        when(read.load(PROJECT)).thenReturn(revalidated);
        when(validation.validate(PROJECT)).thenReturn(valid());
        when(read.catalog(PROJECT)).thenReturn(catalog());
        when(generationCatalog.loadRequiredForGeneration(PROJECT))
                .thenThrow(new ProjectRobotCatalogUnavailableException(
                        "activation predates logical validation", "CATALOG_ACTIVATION_MISSING"))
                .thenReturn(mock(ProjectRobotCatalogSnapshot.class));

        assertThat(service().prepare(PROJECT).status()).isEqualTo("READY");

        verify(admin).activate(PROJECT,
                new com.scholarmba.ai.robot.catalog.admin.dto.VersionedCatalogRequest(VERSION));
        verify(admin, never()).validate(any(), any());
    }

    @Test
    void missingValidatedConfigurationVersionIsValidatedWithoutNullUnboxing() {
        when(read.load(PROJECT)).thenReturn(view(false, false), view(true, false));
        when(validation.validate(PROJECT)).thenReturn(valid());
        when(read.catalog(PROJECT)).thenReturn(catalog());
        when(generationCatalog.loadRequiredForGeneration(PROJECT))
                .thenThrow(new ProjectRobotCatalogUnavailableException("validation missing"))
                .thenReturn(mock(ProjectRobotCatalogSnapshot.class));

        var result = service().prepare(PROJECT);

        assertThat(result.status()).isEqualTo("READY");
        verify(admin).validate(PROJECT,
                new com.scholarmba.ai.robot.catalog.admin.dto.VersionedCatalogRequest(VERSION));
        var order = inOrder(admin, certification, physicalProof);
        order.verify(admin).validate(PROJECT,
                new com.scholarmba.ai.robot.catalog.admin.dto.VersionedCatalogRequest(VERSION));
        order.verify(certification).certify(PROJECT, VERSION);
        order.verify(physicalProof).apply(PROJECT, VERSION);
    }

    @Test
    void integrityMismatchBlocksAutomationInsteadOfReplacingEvidence() {
        when(read.load(PROJECT)).thenReturn(view(true, false));
        when(validation.validate(PROJECT)).thenReturn(valid());
        when(generationCatalog.loadRequiredForGeneration(PROJECT)).thenThrow(
                new ProjectRobotCatalogUnavailableException("manifest mismatch", "CATALOG_MANIFEST_MISMATCH"));
        when(read.catalog(PROJECT)).thenReturn(catalog());

        var result = service().prepare(PROJECT);

        assertThat(result.status()).isEqualTo("BLOCKED");
        assertThat(result.blockedCode()).isEqualTo("CATALOG_MANIFEST_MISMATCH");
        verify(certification, never()).certify(any(), anyLong());
        verify(physicalProof, never()).apply(any(), anyLong());
        verify(admin, never()).activate(any(), any());
    }

    @Test
    void refusesAnyProjectOtherThanConfiguredDemo() {
        assertThatThrownBy(() -> service().prepare(UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("LOCAL_DEMO_PROJECT_ONLY");
        verify(read, never()).load(any());
    }

    @Test
    void refusesLocalProfileMixedWithNonLocalProfile() {
        environment.setActiveProfiles("local", "production");
        assertThatThrownBy(() -> service().prepare(PROJECT))
                .isInstanceOf(IllegalStateException.class).hasMessage("LOCAL_CATALOG_PREPARATION_DISABLED");
        verify(read, never()).load(any());
    }

    private LocalDemoCatalogPreparationService service() {
        return new LocalDemoCatalogPreparationService(PROJECT, read, validation, admin, certification,
                physicalProof, generationCatalog, environment);
    }

    private ProjectRobotCatalogAdminView view(boolean validated, boolean active) {
        Instant now = Instant.parse("2026-10-23T10:00:00Z");
        AdminRobotProfile profile = new AdminRobotProfile(PROJECT, "1.0", "Ouvrir", "Fermer",
                active, active, validated ? VERSION : null, validated ? now : null, active ? now : null);
        return new ProjectRobotCatalogAdminView(PROJECT, VERSION, true, profile, List.of(), List.of());
    }

    private CatalogValidationResponse valid() {
        return new CatalogValidationResponse(PROJECT, VERSION, true, List.of(), List.of(), List.of(
                "RESOURCE_PHYSICAL_EXISTENCE", "RESOURCE_CONTENT_SHA256", "RESOURCE_TRANSITIVE_IMPORTS"));
    }

    private ProjectRobotCatalogAdminResponse catalog() {
        return new ProjectRobotCatalogAdminResponse(PROJECT, VERSION, "ACTIVE", "EXECUTABLE", true,
                new RobotProfileAdminResponse("1.0", "Ouvrir", "Fermer", true, true,
                        VERSION, Instant.now(), Instant.now()), List.of(), List.of());
    }
}
