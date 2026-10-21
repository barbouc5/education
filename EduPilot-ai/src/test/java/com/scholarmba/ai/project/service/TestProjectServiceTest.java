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
        environments = mock(TestEnvironmentRepository.class);
        service = new TestProjectService(projects, environments, new EnvironmentUrlValidator("web"));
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

    private TestProject project(boolean active, boolean configured) {
        Instant now = Instant.now();
        return new TestProject(projectId, "demo", "Demo", null, "WEB", active, configured, 1, now, now);
    }

    private TestEnvironment environment(UUID owner, boolean active) {
        Instant now = Instant.now();
        return new TestEnvironment(environmentId, owner, "LOCAL", "Local", "http://localhost:4200",
                "http://web", active, now, now);
    }
}
