package com.scholarmba.ai.robot.catalog.admin.service;

import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.robot.catalog.admin.dto.CatalogValidationResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.ProjectRobotCatalogAdminResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotKeywordArgumentRequest;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotKeywordRequest;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotResourceAssociationRequest;
import com.scholarmba.ai.robot.catalog.admin.dto.VersionedCatalogRequest;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotProfile;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotResource;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeyword;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.admin.model.RobotCatalogAdminException;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotCatalogAdminRepository;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotCatalogAdminWriteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProjectRobotCatalogAdminServiceTest {
    private static final UUID PROJECT_ID = UUID.randomUUID();
    private static final UUID RESOURCE_ID = UUID.randomUUID();
    private final TestProjectRepository projects = mock(TestProjectRepository.class);
    private final RobotCatalogAdminRepository reads = mock(RobotCatalogAdminRepository.class);
    private final RobotCatalogAdminWriteRepository writes = mock(RobotCatalogAdminWriteRepository.class);
    private final ProjectRobotCatalogAdminReadService readService = mock(ProjectRobotCatalogAdminReadService.class);
    private final ProjectRobotCatalogValidationService validation = mock(ProjectRobotCatalogValidationService.class);
    private ProjectRobotCatalogAdminService service;

    @BeforeEach
    void setUp() {
        service = new ProjectRobotCatalogAdminService(projects, reads, writes, readService, validation);
        when(projects.findById(PROJECT_ID)).thenReturn(Optional.of(project(1)));
        when(readService.catalog(PROJECT_ID)).thenReturn(response(2, "DRAFT"));
    }

    @Test
    void createsKeywordWithArgumentsAtomicallyAndInvalidatesPreviousValidation() {
        RobotKeywordRequest request = keywordRequest(1);
        when(writes.activeAssociatedResourceExists(PROJECT_ID, RESOURCE_ID)).thenReturn(true);
        when(writes.advanceVersion(PROJECT_ID, 1)).thenReturn(true);

        var result = service.createKeyword(PROJECT_ID, request);

        assertThat(result.configurationVersion()).isEqualTo(2);
        verify(writes).insertKeyword(eq(PROJECT_ID), eq(request), eq("alleralapage"));
        verify(writes).invalidate(PROJECT_ID, false);
        verify(writes).advanceVersion(PROJECT_ID, 1);
    }

    @Test
    void associatesOnlyApprovedResourceAndInvalidatesResourceCertification() {
        when(writes.approvedResourceExists(RESOURCE_ID)).thenReturn(true);
        when(writes.advanceVersion(PROJECT_ID, 1)).thenReturn(true);

        service.associateResource(PROJECT_ID, RESOURCE_ID, new RobotResourceAssociationRequest(3, 1L));

        verify(writes).associateResource(PROJECT_ID, RESOURCE_ID, 3);
        verify(writes).invalidate(PROJECT_ID, true);
    }

    @Test
    void contentChangeAdvancesVersionAndInvalidatesOnlyTheCurrentCatalogProof() {
        when(writes.lockProjectVersion(PROJECT_ID)).thenReturn(Optional.of(3L));
        when(writes.activeAssociatedResourceExists(PROJECT_ID, RESOURCE_ID)).thenReturn(true);
        when(writes.lockOtherActiveProjectsUsingResource(PROJECT_ID, RESOURCE_ID)).thenReturn(List.of());
        when(writes.advanceVersion(PROJECT_ID, 3L)).thenReturn(true);
        when(writes.clearPhysicalProof(RESOURCE_ID)).thenReturn(true);
        when(readService.catalog(PROJECT_ID)).thenReturn(response(4, "DRAFT"));

        var result = service.resourceContentChanged(PROJECT_ID, RESOURCE_ID, new VersionedCatalogRequest(3L));

        assertThat(result.configurationVersion()).isEqualTo(4);
        assertThat(result.state()).isEqualTo("DRAFT");
        verify(writes).clearPhysicalProof(RESOURCE_ID);
        verify(writes).invalidate(PROJECT_ID, true);
    }

    @Test
    void contentChangeRejectsAResourceSharedByAnotherActiveCatalog() {
        UUID otherProject = UUID.randomUUID();
        when(writes.lockProjectVersion(PROJECT_ID)).thenReturn(Optional.of(3L));
        when(writes.activeAssociatedResourceExists(PROJECT_ID, RESOURCE_ID)).thenReturn(true);
        when(writes.lockOtherActiveProjectsUsingResource(PROJECT_ID, RESOURCE_ID)).thenReturn(List.of(otherProject));

        assertThatThrownBy(() -> service.resourceContentChanged(PROJECT_ID, RESOURCE_ID, new VersionedCatalogRequest(3L)))
                .isInstanceOfSatisfying(RobotCatalogAdminException.class, exception -> {
                    assertThat(exception.code()).isEqualTo("RESOURCE_SHARED_BY_ACTIVE_CATALOG");
                    assertThat(exception.dependencies()).containsExactly(otherProject.toString());
                });
        verify(writes, never()).advanceVersion(any(), anyLong());
        verify(writes, never()).clearPhysicalProof(any());
    }

    @Test
    void contentChangeRejectsAStaleConfigurationBeforeChangingProof() {
        when(writes.lockProjectVersion(PROJECT_ID)).thenReturn(Optional.of(4L));

        assertThatThrownBy(() -> service.resourceContentChanged(PROJECT_ID, RESOURCE_ID, new VersionedCatalogRequest(3L)))
                .isInstanceOfSatisfying(RobotCatalogAdminException.class,
                        exception -> assertThat(exception.code()).isEqualTo("CONFIGURATION_VERSION_CONFLICT"));
        verify(writes, never()).clearPhysicalProof(any());
    }

    @Test
    void modifyingActiveKeywordAdvancesVersionAndRemovesPreviousActivation() {
        UUID keywordId = UUID.randomUUID();
        RobotKeywordRequest request = keywordRequest(1);
        when(reads.findKeyword(PROJECT_ID, keywordId)).thenReturn(Optional.of(new AdminRobotKeyword(
                keywordId, PROJECT_ID, RESOURCE_ID, "Ancien nom", "anciennom", null, true, 0, List.of())));
        when(writes.activeAssociatedResourceExists(PROJECT_ID, RESOURCE_ID)).thenReturn(true);
        when(writes.advanceVersion(PROJECT_ID, 1)).thenReturn(true);
        when(readService.catalog(PROJECT_ID)).thenReturn(response(2, "DRAFT"));

        var result = service.updateKeyword(PROJECT_ID, keywordId, request);

        assertThat(result.configurationVersion()).isEqualTo(2);
        assertThat(result.state()).isEqualTo("DRAFT");
        verify(writes).updateKeyword(eq(PROJECT_ID), eq(keywordId), eq(request), eq("alleralapage"));
        verify(writes).invalidate(PROJECT_ID, false);
    }

    @Test
    void rejectsUnknownResourceBeforeVersionChange() {
        when(writes.approvedResourceExists(RESOURCE_ID)).thenReturn(false);

        assertThatThrownBy(() -> service.associateResource(
                PROJECT_ID, RESOURCE_ID, new RobotResourceAssociationRequest(0, 1L)))
                .isInstanceOf(RobotCatalogAdminException.class)
                .extracting(exception -> ((RobotCatalogAdminException) exception).code())
                .isEqualTo("RESOURCE_NOT_APPROVED");
        verify(writes, never()).advanceVersion(any(), eq(1L));
    }

    @Test
    void refusesResourceUsedByActiveKeywordsWithFunctionalDependencies() {
        when(writes.associatedResourceExists(PROJECT_ID, RESOURCE_ID)).thenReturn(true);
        when(writes.activeKeywordDependencies(PROJECT_ID, RESOURCE_ID))
                .thenReturn(List.of("Aller a la page", "Verifier le titre"));

        assertThatThrownBy(() -> service.dissociateResource(
                PROJECT_ID, RESOURCE_ID, new VersionedCatalogRequest(1L)))
                .isInstanceOfSatisfying(RobotCatalogAdminException.class, exception -> {
                    assertThat(exception.code()).isEqualTo("RESOURCE_IN_USE");
                    assertThat(exception.dependencies()).containsExactly("Aller a la page", "Verifier le titre");
                });
        verify(writes, never()).advanceVersion(any(), eq(1L));
    }

    @Test
    void detectsOptimisticConflictBeforeAnyCatalogWrite() {
        when(writes.activeAssociatedResourceExists(PROJECT_ID, RESOURCE_ID)).thenReturn(true);
        when(writes.advanceVersion(PROJECT_ID, 1)).thenReturn(false);

        assertThatThrownBy(() -> service.createKeyword(PROJECT_ID, keywordRequest(1)))
                .isInstanceOfSatisfying(RobotCatalogAdminException.class,
                        exception -> assertThat(exception.code()).isEqualTo("CONFIGURATION_VERSION_CONFLICT"));
        verify(writes, never()).insertKeyword(any(), any(), any());
        verify(writes, never()).invalidate(any(), eq(false));
    }

    @Test
    void validationLocksCurrentVersionWithoutIncrementAndStoresIt() {
        when(writes.lockProjectVersion(PROJECT_ID)).thenReturn(Optional.of(4L));
        when(validation.validate(PROJECT_ID)).thenReturn(validReport(4));
        when(reads.findProfile(PROJECT_ID)).thenReturn(Optional.of(profile(4L, null)));
        when(readService.catalog(PROJECT_ID)).thenReturn(response(4, "VALIDATED"));

        var result = service.validate(PROJECT_ID, new VersionedCatalogRequest(4L));

        assertThat(result.catalog().configurationVersion()).isEqualTo(4);
        verify(writes).markValidated(PROJECT_ID, 4);
        verify(writes, never()).advanceVersion(any(), eq(4L));
    }

    @Test
    void validationPreservesHistoricalActiveCatalogWithoutPhysicalProof() {
        Instant activatedAt = Instant.parse("2026-01-01T00:00:00Z");
        when(writes.lockProjectVersion(PROJECT_ID)).thenReturn(Optional.of(1L));
        when(validation.validate(PROJECT_ID)).thenReturn(validReport(1));
        when(reads.findProfile(PROJECT_ID)).thenReturn(Optional.of(new AdminRobotProfile(
                PROJECT_ID, "1.0", "Ouvrir le navigateur", "Fermer le navigateur avec diagnostic",
                true, true, 1L, Instant.now(), activatedAt)));
        when(readService.catalog(PROJECT_ID)).thenReturn(new ProjectRobotCatalogAdminResponse(
                PROJECT_ID, 1, "ACTIVE", "EXECUTABLE", true, null, List.of(), List.of()));

        var result = service.validate(PROJECT_ID, new VersionedCatalogRequest(1L));

        assertThat(result.catalog().state()).isEqualTo("ACTIVE");
        assertThat(result.catalog().configurationVersion()).isEqualTo(1);
        assertThat(result.catalog().robotConfigured()).isTrue();
        verify(writes).markValidated(PROJECT_ID, 1);
        verify(writes, never()).activate(PROJECT_ID);
        verify(writes, never()).deactivate(PROJECT_ID);
        verify(writes, never()).advanceVersion(any(), anyLong());
    }

    @Test
    void validationMovesDraftToValidatedWithoutImplicitActivation() {
        when(writes.lockProjectVersion(PROJECT_ID)).thenReturn(Optional.of(3L));
        when(validation.validate(PROJECT_ID)).thenReturn(validReport(3));
        when(reads.findProfile(PROJECT_ID)).thenReturn(Optional.of(profile(null, null)));
        when(readService.catalog(PROJECT_ID)).thenReturn(response(3, "VALIDATED"));

        var result = service.validate(PROJECT_ID, new VersionedCatalogRequest(3L));

        assertThat(result.catalog().state()).isEqualTo("VALIDATED");
        verify(writes).markValidated(PROJECT_ID, 3);
        verify(writes, never()).activate(PROJECT_ID);
    }

    @Test
    void revalidationKeepsValidatedOrExplicitlyDeactivatedCatalogNonActive() {
        when(writes.lockProjectVersion(PROJECT_ID)).thenReturn(Optional.of(6L));
        when(validation.validate(PROJECT_ID)).thenReturn(validReport(6));
        when(reads.findProfile(PROJECT_ID)).thenReturn(Optional.of(profile(6L, null)));
        when(readService.catalog(PROJECT_ID)).thenReturn(response(6, "VALIDATED"));

        assertThat(service.deactivate(PROJECT_ID, new VersionedCatalogRequest(6L)).state())
                .isEqualTo("VALIDATED");
        assertThat(service.validate(PROJECT_ID, new VersionedCatalogRequest(6L)).catalog().state())
                .isEqualTo("VALIDATED");
        verify(writes).deactivate(PROJECT_ID);
        verify(writes, never()).activate(PROJECT_ID);
    }

    @Test
    void staleValidationVersionChangesNothing() {
        when(writes.lockProjectVersion(PROJECT_ID)).thenReturn(Optional.of(8L));

        assertThatThrownBy(() -> service.validate(PROJECT_ID, new VersionedCatalogRequest(7L)))
                .isInstanceOfSatisfying(RobotCatalogAdminException.class,
                        exception -> assertThat(exception.code()).isEqualTo("CONFIGURATION_VERSION_CONFLICT"));
        verify(writes, never()).markValidated(any(), anyLong());
        verify(writes, never()).activate(any());
        verify(writes, never()).deactivate(any());
    }

    @Test
    void refusesObsoleteAndPhysicallyUnverifiedActivation() {
        when(writes.lockProjectVersion(PROJECT_ID)).thenReturn(Optional.of(5L));
        when(readService.load(PROJECT_ID)).thenReturn(view(5, 4L, null));
        assertThatThrownBy(() -> service.activate(PROJECT_ID, new VersionedCatalogRequest(5L)))
                .isInstanceOfSatisfying(RobotCatalogAdminException.class,
                        exception -> assertThat(exception.code()).isEqualTo("CATALOG_VALIDATION_OBSOLETE"));

        when(readService.load(PROJECT_ID)).thenReturn(view(5, 5L, null));
        when(validation.validate(PROJECT_ID)).thenReturn(validReport(5));
        assertThatThrownBy(() -> service.activate(PROJECT_ID, new VersionedCatalogRequest(5L)))
                .isInstanceOfSatisfying(RobotCatalogAdminException.class, exception -> {
                    assertThat(exception.code()).isEqualTo("RESOURCE_PHYSICAL_VERIFICATION_REQUIRED");
                    assertThat(exception.dependencies()).containsExactly("common");
                });
        verify(writes, never()).activate(PROJECT_ID);
    }

    @Test
    void rollbackBoundaryCoversVersionAdvanceAndAtomicKeywordReplacement() throws Exception {
        assertThat(ProjectRobotCatalogAdminService.class
                .getMethod("updateKeyword", UUID.class, UUID.class, RobotKeywordRequest.class)
                .isAnnotationPresent(org.springframework.transaction.annotation.Transactional.class)).isTrue();
        assertThat(RobotCatalogAdminWriteRepository.class.getDeclaredMethod(
                "updateKeyword", UUID.class, UUID.class, RobotKeywordRequest.class, String.class)).isNotNull();
    }

    private RobotKeywordRequest keywordRequest(long version) {
        return new RobotKeywordRequest(RESOURCE_ID, "Aller a la page", "Navigation", 0, true,
                List.of(new RobotKeywordArgumentRequest(0, "path", "ROUTE", 32, true,
                        List.of("/cours", "/classes"))), version);
    }

    private ProjectRobotCatalogAdminView view(long version, Long validated, Instant verifiedAt) {
        return new ProjectRobotCatalogAdminView(PROJECT_ID, version, false, profile(validated, null),
                List.of(new AdminRobotResource(RESOURCE_ID, "common", "Common", "common.robot",
                        null, verifiedAt, true, true, true, 0)), List.of());
    }

    private AdminRobotProfile profile(Long validated, Instant activated) {
        return new AdminRobotProfile(PROJECT_ID, "1.0", "Ouvrir", "Fermer", false, false,
                validated, validated == null ? null : Instant.now(), activated);
    }

    private CatalogValidationResponse validReport(long version) {
        return new CatalogValidationResponse(PROJECT_ID, version, true, List.of(), List.of(), List.of());
    }

    private ProjectRobotCatalogAdminResponse response(long version, String state) {
        return new ProjectRobotCatalogAdminResponse(PROJECT_ID, version, state, "NON_EXECUTABLE", false,
                null, List.of(), List.of());
    }

    private TestProject project(long version) {
        Instant now = Instant.now();
        return new TestProject(PROJECT_ID, "project", "Project", null, "WEB", true, false,
                version, 1, now, now);
    }
}
