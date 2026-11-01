package com.scholarmba.ai.project.service;

import com.scholarmba.ai.project.model.ProjectConfigurationException;
import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.project.model.TestEnvironment;
import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.project.dto.ProjectRequest;
import com.scholarmba.ai.project.repository.TestEnvironmentRepository;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

class TestProjectServiceTest {
    private final UUID projectId = UUID.randomUUID();
    private final UUID environmentId = UUID.randomUUID();
    private TestProjectRepository projects;
    private TestEnvironmentRepository environments;
    private TestProjectService service;

    @BeforeEach
    void setUp() {
        projects = mock(TestProjectRepository.class);
        when(projects.lockAvailableTestEngine(com.scholarmba.ai.project.model.TestEngine.ROBOT_FRAMEWORK)).thenReturn(true);
        environments = mock(TestEnvironmentRepository.class);
        service = new TestProjectService(projects, environments, new EnvironmentUrlValidator("web"));
    }

    @Test
    void rejectsInactiveImplementedEngineBeforeInsertion() {
        when(projects.lockAvailableTestEngine(com.scholarmba.ai.project.model.TestEngine.ROBOT_FRAMEWORK)).thenReturn(false);
        assertThatThrownBy(() -> service.createProject(new ProjectRequest("inactive", "Inactive", null, "WEB", true, 1L)))
                .isInstanceOf(com.scholarmba.ai.project.model.ProjectTestEngineException.class);
        verify(projects, never()).insert(any());
    }

    @Test
    void resolvesAnActiveRobotReadyContextAndChecksOwnership() {
        TestProject project = project(true, true);
        TestEnvironment environment = environment(projectId, true);
        when(projects.findById(projectId)).thenReturn(Optional.of(project));
        when(environments.findById(environmentId)).thenReturn(Optional.of(environment));

        assertThat(service.resolveContext(projectId, environmentId, true).environment()).isEqualTo(environment);

        when(environments.findById(environmentId)).thenReturn(Optional.of(environment(UUID.randomUUID(), true)));
        assertThatThrownBy(() -> service.resolveContext(projectId, environmentId, true))
                .isInstanceOf(ProjectNotFoundException.class);
    }

    @Test
    void blocksInactiveAndNotYetRobotConfiguredProjects() {
        when(environments.findById(environmentId)).thenReturn(Optional.of(environment(projectId, true)));
        when(projects.findById(projectId)).thenReturn(Optional.of(project(true, false)));
        assertThatThrownBy(() -> service.resolveContext(projectId, environmentId, true))
                .isInstanceOf(ProjectConfigurationException.class)
                .hasMessageContaining("pas encore configure");

        when(projects.findById(projectId)).thenReturn(Optional.of(project(false, true)));
        assertThatThrownBy(() -> service.resolveContext(projectId, environmentId, true))
                .isInstanceOf(ProjectConfigurationException.class)
                .hasMessageContaining("inactif");
    }

    @Test
    void requiresProjectAndEnvironmentTogether() {
        assertThatThrownBy(() -> service.resolveContext(projectId, null, true))
                .isInstanceOf(ProjectConfigurationException.class);
    }

    @Test
    void defaultsLegacyCallsToEduPilotLocal() {
        TestProject project = project(true, true);
        TestEnvironment environment = environment(projectId, true);
        when(projects.findByTechnicalKey(TestProjectService.DEFAULT_PROJECT_KEY))
                .thenReturn(Optional.of(project));
        when(environments.findByProjectAndCode(projectId, TestProjectService.DEFAULT_ENVIRONMENT_CODE))
                .thenReturn(Optional.of(environment));

        TestProjectService.ProjectEnvironmentContext context = service.resolveContext(null, null, true);

        assertThat(context.project()).isEqualTo(project);
        assertThat(context.environment()).isEqualTo(environment);
    }

    @Test
    void createsUnconfiguredProjectWithoutEnvironmentOrRobotConfiguration() {
        when(projects.insert(any(TestProject.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TestProject created = service.createProject(new ProjectRequest(
                "application-a", "Application A", null, "WEB", true, 1L
        ));

        assertThat(created.robotConfigured()).isFalse();
        assertThat(created.configurationVersion()).isEqualTo(1);
        verify(environments, never()).insert(any(TestEnvironment.class));
    }

    @Test
    void administrativeSaveUsesProjectRevisionIndependentlyOfCatalogVersion() {
        Instant now = Instant.now();
        var current = new TestProject(projectId, "demo", "Demo", null, "WEB", true, true, 4, 9, now, now);
        var saved = new TestProject(projectId, "demo", "Renamed", "Description", "WEB", true, true, 4, 10, now, now);
        when(projects.findById(projectId)).thenReturn(Optional.of(current));
        when(projects.update(projectId, "Renamed", "Description", "WEB", true, 9))
                .thenReturn(Optional.of(saved));

        assertThat(service.updateProject(projectId,
                new ProjectRequest("demo", "Renamed", "Description", "WEB", true, 9L))).isEqualTo(saved);
        verify(projects).update(projectId, "Renamed", "Description", "WEB", true, 9);
    }

    @Test
    void missingRevisionIsRejectedWithoutRepositoryWriteOrCatalogVersionFallback() {
        when(projects.findById(projectId)).thenReturn(Optional.of(project(true, true)));
        assertThatThrownBy(() -> service.updateProject(projectId,
                new ProjectRequest("demo", "Demo", null, "WEB", true, null)))
                .isInstanceOf(ProjectConfigurationException.class).hasMessageContaining("Révision");
        verify(projects).findById(projectId);
        org.mockito.Mockito.verifyNoMoreInteractions(projects);
    }

    @Test
    void staleAdministrativeRevisionIsExplicitConflict() {
        when(projects.findById(projectId)).thenReturn(Optional.of(project(true, true)));
        when(projects.update(projectId, "Demo", null, "WEB", true, 7)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.updateProject(projectId,
                new ProjectRequest("demo", "Demo", null, "WEB", true, 7L)))
                .isInstanceOf(com.scholarmba.ai.project.model.ProjectRevisionConflictException.class);
    }

    @Test void explicitRobotEngineIsPersistedAndMissingEngineDefaultsToRobot() {
        when(projects.insert(any(TestProject.class))).thenAnswer(i -> i.getArgument(0));
        for (String engine : new String[]{null, "ROBOT_FRAMEWORK"}) {
            var created = service.createProject(new ProjectRequest("test-project", "Test", null, "WEB", true, 1L, engine));
            assertThat(created.testEngine()).isEqualTo(com.scholarmba.ai.project.model.TestEngine.ROBOT_FRAMEWORK);
        }
    }

    @Test void unsupportedEnginesAreRejectedBeforeInsertion() {
        for (String engine : new String[]{"PLAYWRIGHT", "PLAYWRIGHT_NATIVE", "UNKNOWN", "", "robot_framework"}) {
            assertThatThrownBy(() -> service.createProject(new ProjectRequest("test-project", "Test", null, "WEB", true, 1L, engine)))
                    .isInstanceOf(com.scholarmba.ai.project.model.ProjectTestEngineException.class)
                    .hasMessageContaining("non pris en charge");
        }
        verify(projects, never()).insert(any());
    }

    @Test void engineChangesAreRefusedBeforeAdministrativeWrite() {
        when(projects.findById(projectId)).thenReturn(Optional.of(project(true,true)));
        assertThatThrownBy(() -> service.updateProject(projectId,
                new ProjectRequest("demo", "Demo", null, "WEB", true, 1L, "PLAYWRIGHT_NATIVE")))
                .isInstanceOf(com.scholarmba.ai.project.model.ProjectTestEngineException.class)
                .hasMessageContaining("ne peut pas être modifié");
        verify(projects, never()).update(any(), any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean(), org.mockito.ArgumentMatchers.anyLong());
    }

    private TestProject project(boolean active, boolean configured) {
        Instant now = Instant.now();
        return new TestProject(projectId, "demo", "Demo", null, "WEB", active, configured, 1, 1, now, now);
    }

    private TestEnvironment environment(UUID owner, boolean active) {
        Instant now = Instant.now();
        return new TestEnvironment(environmentId, owner, "LOCAL", "Local", "http://localhost:4200",
                "http://web", active, now, now);
    }
}
