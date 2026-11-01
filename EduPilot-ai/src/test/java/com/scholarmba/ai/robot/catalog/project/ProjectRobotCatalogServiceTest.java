package com.scholarmba.ai.robot.catalog.project;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.robot.catalog.RobotKeywordCatalog;
import com.scholarmba.ai.robot.catalog.RobotKeywordCatalogService;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.admin.service.ProjectRobotCatalogAdminReadService;
import com.scholarmba.ai.robot.catalog.certification.CatalogEligibilityResult;
import com.scholarmba.ai.robot.catalog.certification.CatalogEligibilityStatus;
import com.scholarmba.ai.robot.catalog.certification.CertifiedCatalogEligibilityService;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProjectRobotCatalogServiceTest {
    private static final UUID EDUPILOT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID RESOURCE_ID = UUID.fromString("00000000-0000-0000-0000-000000002001");
    private static final UUID ROUTE_KEYWORD_ID = UUID.fromString("00000000-0000-0000-0000-000000003001");
    private static final UUID SHELL_KEYWORD_ID = UUID.fromString("00000000-0000-0000-0000-000000003002");
    private static final UUID TITLE_KEYWORD_ID = UUID.fromString("00000000-0000-0000-0000-000000003003");
    private static final UUID ROUTE_ARGUMENT_ID = UUID.fromString("00000000-0000-0000-0000-000000004001");
    private static final UUID TITLE_ARGUMENT_ID = UUID.fromString("00000000-0000-0000-0000-000000004002");

    private TestProjectRepository projects;
    private RobotResourceRepository resources;
    private ProjectRobotKeywordRepository keywords;
    private ProjectRobotProfileRepository profiles;
    private ProjectRobotCatalogAdminReadService adminCatalogs;
    private CertifiedCatalogEligibilityService eligibility;
    private ProjectRobotCatalogService service;

    @BeforeEach
    void setUp() {
        projects = mock(TestProjectRepository.class);
        resources = mock(RobotResourceRepository.class);
        keywords = mock(ProjectRobotKeywordRepository.class);
        profiles = mock(ProjectRobotProfileRepository.class);
        adminCatalogs = mock(ProjectRobotCatalogAdminReadService.class);
        eligibility = mock(CertifiedCatalogEligibilityService.class);
        service = new ProjectRobotCatalogService(projects, resources, keywords, profiles, adminCatalogs, eligibility);
        when(eligibility.evaluate(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any())).thenReturn(CatalogEligibilityResult.eligibleResult());
    }

    @Test
    void postgresSnapshotIsFunctionallyEquivalentToHistoricalJsonCatalog() {
        configureEduPilotCatalog();
        RobotKeywordCatalogService historicalService = new RobotKeywordCatalogService(new ObjectMapper());
        historicalService.initialize();

        ProjectRobotCatalogSnapshot snapshot = service.findByProjectId(EDUPILOT_ID).orElseThrow();
        RobotKeywordCatalog historical = historicalService.getCatalog();

        assertThat(snapshot.toLegacyCatalog()).isEqualTo(historical);
        assertThat(snapshot.keywords()).extracting(ProjectRobotKeyword::name).containsExactly(
                "Aller a la page EduPilot",
                "Verifier le shell EduPilot",
                "Verifier le titre de page"
        );
        assertThat(snapshot.keywords()).extracting(ProjectRobotKeyword::businessDescription)
                .containsOnlyNulls();
        assertThat(snapshot.resources()).extracting(ProjectRobotResource::relativePath)
                .containsExactly("common.robot");
        assertThat(snapshot.profile().testSetupKeyword()).isEqualTo("Ouvrir le navigateur");
        assertThat(snapshot.profile().testTeardownKeyword())
                .isEqualTo("Fermer le navigateur avec diagnostic");
        assertThat(snapshot.configurationVersion()).isEqualTo(7);
    }

    @Test
    void preservesResourceKeywordArgumentAndAllowedValueOrder() {
        configureEduPilotCatalog();

        ProjectRobotCatalogSnapshot snapshot = service.findByProjectId(EDUPILOT_ID).orElseThrow();

        assertThat(snapshot.resources()).extracting(ProjectRobotResource::importOrder).containsExactly(0);
        assertThat(snapshot.keywords()).extracting(ProjectRobotKeyword::displayOrder).containsExactly(0, 1, 2);
        ProjectRobotKeywordArgument route = snapshot.keywords().getFirst().arguments().getFirst();
        assertThat(route.position()).isZero();
        assertThat(route.type()).isEqualTo("ROUTE");
        assertThat(route.maxLength()).isEqualTo(32);
        assertThat(route.allowedValues()).containsExactly(
                "/dashboard", "/eleves", "/classes", "/enseignants", "/cours",
                "/notes", "/absences", "/bulletins", "/ia", "/administration"
        );
        ProjectRobotKeywordArgument title = snapshot.keywords().get(2).arguments().getFirst();
        assertThat(title.type()).isEqualTo("TEXT");
        assertThat(title.maxLength()).isEqualTo(120);
        assertThat(title.allowedValues()).isEmpty();
    }

    @Test
    void isolatesEveryReadByProjectId() {
        configureEduPilotCatalog();

        service.findByProjectId(EDUPILOT_ID).orElseThrow();

        verify(projects).findById(EDUPILOT_ID);
        verify(profiles).findByProjectId(EDUPILOT_ID);
        verify(resources).findActiveByProjectId(EDUPILOT_ID);
        verify(keywords).findActiveByProjectId(EDUPILOT_ID);
    }

    @Test
    void keepsCatalogsOfTwoProjectsIsolated() {
        UUID otherProjectId = UUID.randomUUID();
        UUID otherResourceId = UUID.randomUUID();
        when(projects.findById(EDUPILOT_ID)).thenReturn(Optional.of(project(EDUPILOT_ID, 7)));
        when(projects.findById(otherProjectId)).thenReturn(Optional.of(project(otherProjectId, 3)));
        when(profiles.findByProjectId(EDUPILOT_ID)).thenReturn(Optional.of(new ProjectRobotProfile(
                EDUPILOT_ID, "1.0", "Ouvrir le navigateur", "Fermer le navigateur", true, true
        )));
        when(profiles.findByProjectId(otherProjectId)).thenReturn(Optional.of(new ProjectRobotProfile(
                otherProjectId, "1.0", null, null, true, true
        )));
        when(resources.findActiveByProjectId(EDUPILOT_ID)).thenReturn(List.of(new ProjectRobotResource(
                RESOURCE_ID, "common", "Common", "common.robot", null, 0
        )));
        when(resources.findActiveByProjectId(otherProjectId)).thenReturn(List.of(new ProjectRobotResource(
                otherResourceId, "other", "Other", "other.resource", null, 0
        )));
        when(keywords.findActiveByProjectId(EDUPILOT_ID)).thenReturn(keywords());
        when(keywords.findActiveByProjectId(otherProjectId)).thenReturn(List.of(new ProjectRobotKeyword(
                UUID.randomUUID(), otherResourceId, "Verifier autre application", "verifierautreapplication",
                null, 0, List.of()
        )));

        ProjectRobotCatalogSnapshot edupilot = service.findByProjectId(EDUPILOT_ID).orElseThrow();
        ProjectRobotCatalogSnapshot other = service.findByProjectId(otherProjectId).orElseThrow();

        assertThat(edupilot.keywords()).extracting(ProjectRobotKeyword::name)
                .doesNotContain("Verifier autre application");
        assertThat(other.keywords()).extracting(ProjectRobotKeyword::name)
                .containsExactly("Verifier autre application");
        assertThat(other.resources()).extracting(ProjectRobotResource::relativePath)
                .containsExactly("other.resource");
    }

    @Test
    void returnsEmptyAndDoesNotLoadChildrenWhenProjectHasNoCatalog() {
        UUID otherProjectId = UUID.randomUUID();
        when(projects.findById(otherProjectId)).thenReturn(Optional.of(project(otherProjectId, 1)));
        when(profiles.findByProjectId(otherProjectId)).thenReturn(Optional.empty());

        assertThat(service.findByProjectId(otherProjectId)).isEmpty();
        verify(resources, never()).findActiveByProjectId(otherProjectId);
        verify(keywords, never()).findActiveByProjectId(otherProjectId);
    }

    @Test
    void snapshotCollectionsAreImmutable() {
        configureEduPilotCatalog();
        ProjectRobotCatalogSnapshot snapshot = service.findByProjectId(EDUPILOT_ID).orElseThrow();

        assertThatThrownBy(() -> snapshot.resources().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snapshot.keywords().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snapshot.keywords().getFirst().arguments().getFirst().allowedValues().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsMissingInactiveOrIncompleteCatalogForGeneration() {
        when(projects.findById(EDUPILOT_ID)).thenReturn(Optional.of(project(EDUPILOT_ID, 7)));
        when(profiles.findByProjectId(EDUPILOT_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.loadRequiredForGeneration(EDUPILOT_ID))
                .isInstanceOf(ProjectRobotCatalogUnavailableException.class)
                .hasMessageContaining("Aucun catalogue")
                .satisfies(exception -> {
                    ProjectRobotCatalogUnavailableException unavailable =
                            (ProjectRobotCatalogUnavailableException) exception;
                    assertThat(unavailable.configurationVersion()).isEqualTo(7L);
                    assertThat(unavailable.catalogEligibilityStatus()).isEqualTo("CATALOG_CONFIGURATION_INVALID");
                });

        when(profiles.findByProjectId(EDUPILOT_ID)).thenReturn(Optional.of(new ProjectRobotProfile(
                EDUPILOT_ID, "1.0", "Ouvrir", "Fermer", false, true
        )));
        assertThatThrownBy(() -> service.loadRequiredForGeneration(EDUPILOT_ID))
                .isInstanceOf(ProjectRobotCatalogUnavailableException.class)
                .hasMessageContaining("incomplet ou inactif");

        when(profiles.findByProjectId(EDUPILOT_ID)).thenReturn(Optional.of(new ProjectRobotProfile(
                EDUPILOT_ID, "1.0", "Ouvrir", "Fermer", true, true
        )));
        when(resources.findActiveByProjectId(EDUPILOT_ID)).thenReturn(List.of());
        when(keywords.findActiveByProjectId(EDUPILOT_ID)).thenReturn(List.of());
        assertThatThrownBy(() -> service.loadRequiredForGeneration(EDUPILOT_ID))
                .isInstanceOf(ProjectRobotCatalogUnavailableException.class)
                .hasMessageContaining("vide");
    }

    @Test
    void rejectsUnsafeResourcePathEvenIfPersistenceIsCompromised() {
        configureEduPilotCatalog();
        when(resources.findActiveByProjectId(EDUPILOT_ID)).thenReturn(List.of(new ProjectRobotResource(
                RESOURCE_ID, "common", "Common", "../secret.robot", null, 0
        )));

        assertThatThrownBy(() -> service.loadRequiredForGeneration(EDUPILOT_ID))
                .isInstanceOf(ProjectRobotCatalogUnavailableException.class)
                .hasMessageContaining("ressource");
    }

    @Test
    void requiresExplicitCertifiedEligibilityAfterStructuralValidation() {
        configureEduPilotCatalog();
        ProjectRobotCatalogAdminView view = mock(ProjectRobotCatalogAdminView.class);
        when(adminCatalogs.load(EDUPILOT_ID)).thenReturn(view);

        ProjectRobotCatalogSnapshot result = service.loadRequiredForGeneration(EDUPILOT_ID);

        assertThat(result.projectId()).isEqualTo(EDUPILOT_ID);
        verify(eligibility).evaluate(EDUPILOT_ID, result, view);
    }

    @Test
    void exposesEligibilityReasonWithoutChangingHistoricalCatalogException() {
        configureEduPilotCatalog();
        ProjectRobotCatalogAdminView view = mock(ProjectRobotCatalogAdminView.class);
        when(adminCatalogs.load(EDUPILOT_ID)).thenReturn(view);
        when(eligibility.evaluate(org.mockito.ArgumentMatchers.eq(EDUPILOT_ID),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(view)))
                .thenReturn(CatalogEligibilityResult.rejected(
                        CatalogEligibilityStatus.CATALOG_CERTIFICATION_EXPIRED,
                        "La certification V4 est expirée"));

        assertThatThrownBy(() -> service.loadRequiredForGeneration(EDUPILOT_ID))
                .isInstanceOf(ProjectRobotCatalogUnavailableException.class)
                .hasMessage("La certification V4 est expirée")
                .extracting("catalogEligibilityStatus")
                .isEqualTo("CATALOG_CERTIFICATION_EXPIRED");
        assertThatThrownBy(() -> service.loadRequiredForGeneration(EDUPILOT_ID))
                .isInstanceOf(ProjectRobotCatalogUnavailableException.class)
                .extracting("configurationVersion").isEqualTo(7L);
    }

    private void configureEduPilotCatalog() {
        when(projects.findById(EDUPILOT_ID)).thenReturn(Optional.of(project(EDUPILOT_ID, 7)));
        when(profiles.findByProjectId(EDUPILOT_ID)).thenReturn(Optional.of(new ProjectRobotProfile(
                EDUPILOT_ID, "1.0", "Ouvrir le navigateur",
                "Fermer le navigateur avec diagnostic", true, true
        )));
        when(resources.findActiveByProjectId(EDUPILOT_ID)).thenReturn(List.of(new ProjectRobotResource(
                RESOURCE_ID, "common", "Ressource commune EduPilot", "common.robot", null, 0
        )));
        when(keywords.findActiveByProjectId(EDUPILOT_ID)).thenReturn(keywords());
    }

    private List<ProjectRobotKeyword> keywords() {
        return List.of(
                new ProjectRobotKeyword(
                        ROUTE_KEYWORD_ID, RESOURCE_ID, "Aller a la page EduPilot", "alleralapageedupilot",
                        null, 0, List.of(new ProjectRobotKeywordArgument(
                        ROUTE_ARGUMENT_ID, 0, "path", "ROUTE", 32, true,
                        List.of("/dashboard", "/eleves", "/classes", "/enseignants", "/cours",
                                "/notes", "/absences", "/bulletins", "/ia", "/administration")
                ))),
                new ProjectRobotKeyword(
                        SHELL_KEYWORD_ID, RESOURCE_ID, "Verifier le shell EduPilot", "verifierleshelledupilot",
                        null, 1, List.of()
                ),
                new ProjectRobotKeyword(
                        TITLE_KEYWORD_ID, RESOURCE_ID, "Verifier le titre de page", "verifierletitredepage",
                        null, 2, List.of(new ProjectRobotKeywordArgument(
                        TITLE_ARGUMENT_ID, 0, "title", "TEXT", 120, true, List.of()
                )))
        );
    }

    private TestProject project(UUID id, long version) {
        Instant now = Instant.now();
        return new TestProject(id, "project-" + id.toString().substring(0, 8), "Projet", null,
                "WEB", true, false, version, 1, now, now);
    }
}
