package com.scholarmba.ai.robot.catalog.admin.service;

import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeyword;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotResource;
import com.scholarmba.ai.robot.catalog.admin.model.RobotCatalogItemNotFoundException;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotCatalogAdminRepository;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotResourceRegistryRepository;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProjectRobotCatalogAdminReadServiceTest {
    private final UUID projectId = UUID.randomUUID();
    private final TestProjectRepository projects = mock(TestProjectRepository.class);
    private final RobotCatalogAdminRepository catalogs = mock(RobotCatalogAdminRepository.class);
    private final RobotResourceRegistryRepository registry = mock(RobotResourceRegistryRepository.class);
    private ProjectRobotCatalogAdminReadService service;

    @BeforeEach
    void setUp() { service = new ProjectRobotCatalogAdminReadService(projects, catalogs, registry); }

    @Test
    void returnsCompleteCatalogIncludingInactiveElementsWithoutChangingVersion() {
        UUID resourceId = UUID.randomUUID();
        when(projects.findById(projectId)).thenReturn(Optional.of(project(projectId, 11)));
        when(catalogs.findProfile(projectId)).thenReturn(Optional.of(new AdminRobotProfile(
                projectId, "1.0", "Ouvrir", "Fermer", false, false, null, null, null)));
        when(catalogs.findAssociatedResources(projectId)).thenReturn(List.of(new AdminRobotResource(
                resourceId, "disabled", "Disabled", "disabled.robot", null, true, true, false, 3)));
        when(catalogs.findKeywords(projectId)).thenReturn(List.of(new AdminRobotKeyword(
                UUID.randomUUID(), projectId, resourceId, "Mot cle inactif", "motcleinactif",
                null, false, 4, List.of())));

        var result = service.catalog(projectId);

        assertThat(result.configurationVersion()).isEqualTo(11);
        assertThat(result.state()).isEqualTo("DRAFT");
        assertThat(result.resources()).singleElement().satisfies(resource ->
                assertThat(resource.associationActive()).isFalse());
        assertThat(result.keywords()).singleElement().satisfies(keyword -> assertThat(keyword.active()).isFalse());
        verify(catalogs).findAssociatedResources(projectId);
        verify(catalogs).findKeywords(projectId);
    }

    @Test
    void exposesAbsentCatalogForExistingProjectAndRejectsUnknownProject() {
        when(projects.findById(projectId)).thenReturn(Optional.of(project(projectId, 1)));
        assertThat(service.catalog(projectId).state()).isEqualTo("ABSENT");

        UUID unknown = UUID.randomUUID();
        when(projects.findById(unknown)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.catalog(unknown)).isInstanceOf(ProjectNotFoundException.class);
    }

    @Test
    void rejectsKeywordOwnedByAnotherProject() {
        UUID foreignKeyword = UUID.randomUUID();
        when(projects.findById(projectId)).thenReturn(Optional.of(project(projectId, 1)));
        when(catalogs.findKeyword(projectId, foreignKeyword)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.keyword(projectId, foreignKeyword))
                .isInstanceOf(RobotCatalogItemNotFoundException.class);
        verify(catalogs).findKeyword(projectId, foreignKeyword);
    }

    @Test
    void registryLookupIsAlwaysScopedWithRequestedProject() {
        when(projects.findById(projectId)).thenReturn(Optional.of(project(projectId, 2)));
        when(registry.findAllForProject(projectId)).thenReturn(List.of());
        assertThat(service.approvedResources(projectId)).isEmpty();
        verify(registry).findAllForProject(projectId);
    }

    @Test
    void keepsTwoProjectCatalogsIsolated() {
        UUID otherProjectId = UUID.randomUUID();
        UUID firstKeywordId = UUID.randomUUID();
        UUID secondKeywordId = UUID.randomUUID();
        when(projects.findById(projectId)).thenReturn(Optional.of(project(projectId, 2)));
        when(projects.findById(otherProjectId)).thenReturn(Optional.of(project(otherProjectId, 5)));
        when(catalogs.findKeywords(projectId)).thenReturn(List.of(new AdminRobotKeyword(
                firstKeywordId, projectId, UUID.randomUUID(), "Premier", "premier", null, false, 0, List.of())));
        when(catalogs.findKeywords(otherProjectId)).thenReturn(List.of(new AdminRobotKeyword(
                secondKeywordId, otherProjectId, UUID.randomUUID(), "Second", "second", null, false, 0, List.of())));

        assertThat(service.catalog(projectId).keywords()).extracting("id").containsExactly(firstKeywordId);
        assertThat(service.catalog(otherProjectId).keywords()).extracting("id").containsExactly(secondKeywordId);
        verify(catalogs).findKeywords(projectId);
        verify(catalogs).findKeywords(otherProjectId);
    }

    private TestProject project(UUID id, long version) {
        Instant now = Instant.now();
        return new TestProject(id, "project", "Project", null, "WEB", true, false, version, 1, now, now);
    }
}
