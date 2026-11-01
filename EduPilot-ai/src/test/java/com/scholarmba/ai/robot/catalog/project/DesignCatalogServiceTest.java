package com.scholarmba.ai.robot.catalog.project;

import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.catalog.admin.model.*;
import com.scholarmba.ai.robot.catalog.admin.service.*;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import com.scholarmba.ai.robot.preview.PreviewCodec;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;

class DesignCatalogServiceTest {
    final ProjectRobotCatalogSnapshot snapshot = RobotTestFixtures.catalogSnapshot();
    final TestProjectRepository projects = mock(TestProjectRepository.class);
    final ProjectRobotCatalogService catalogs = mock(ProjectRobotCatalogService.class);
    final ProjectRobotProfileRepository profiles = mock(ProjectRobotProfileRepository.class);
    final ProjectRobotCatalogAdminReadService admin = mock(ProjectRobotCatalogAdminReadService.class);
    final DesignCatalogService service = new DesignCatalogService(projects, catalogs, profiles, admin, new ProjectRobotCatalogValidationService(admin));

    @BeforeEach void setup() {
        when(projects.findById(snapshot.projectId())).thenReturn(Optional.of(new TestProject(snapshot.projectId(), "test", "Test", null,
                "ANGULAR_SPRING", true, true, snapshot.configurationVersion(), 1, Instant.now(), Instant.now())));
        when(catalogs.findByProjectId(snapshot.projectId())).thenReturn(Optional.of(snapshot));
        when(profiles.isDesignEnabled(snapshot.projectId())).thenReturn(true);
        when(admin.load(snapshot.projectId())).thenReturn(view(snapshot.configurationVersion()));
    }
    ProjectRobotCatalogAdminView view(Long validatedVersion) {
        var p = snapshot.profile();
        return new ProjectRobotCatalogAdminView(snapshot.projectId(), snapshot.configurationVersion(), true,
                new AdminRobotProfile(snapshot.projectId(), p.catalogVersion(), p.testSetupKeyword(), p.testTeardownKeyword(), false, false,
                        validatedVersion, validatedVersion == null ? null : Instant.now(), null),
                snapshot.resources().stream().map(r -> new AdminRobotResource(r.id(), r.technicalKey(), r.displayName(), r.relativePath(), null, true, true, true, r.importOrder())).toList(),
                snapshot.keywords().stream().map(k -> new AdminRobotKeyword(k.id(), snapshot.projectId(), k.resourceId(), k.name(), k.normalizedName(),
                        k.businessDescription(), true, k.displayOrder(), k.arguments().stream().map(a -> new AdminRobotKeywordArgument(a.id(), a.position(), a.name(), a.type(), a.maxLength(), a.required(), a.allowedValues())).toList())).toList());
    }
    @Test void admitsLogicalValidationWithoutActivationPhysicalProofOrCertification() {
        var result = service.loadRequiredForDesign(snapshot.projectId());
        assertThat(result.resources()).allMatch(r -> r.sha256() == null);
        assertThat(result.profile().resourcesConfigured()).isFalse();
        assertThat(result.keywords()).hasSize(3);
        verify(catalogs, never()).loadRequiredForGeneration(any());
    }
    @Test void requiresExplicitCurrentLogicalValidation() {
        when(admin.load(snapshot.projectId())).thenReturn(view(null));
        assertStatus("CATALOG_VALIDATION_MISSING");
        when(admin.load(snapshot.projectId())).thenReturn(view(snapshot.configurationVersion() - 1));
        assertStatus("CATALOG_VALIDATION_OBSOLETE");
    }
    @Test void explicitDisableBlocksDesignEvenWhenValidationIsCurrent() {
        when(profiles.isDesignEnabled(snapshot.projectId())).thenReturn(false);
        assertStatus("CATALOG_DESIGN_DISABLED");
    }
    @Test void rejectsInvalidLogicalConfigurationAndInactiveProject() {
        var good = view(snapshot.configurationVersion());
        when(admin.load(snapshot.projectId())).thenReturn(new ProjectRobotCatalogAdminView(good.projectId(), good.configurationVersion(), true, good.profile(), good.resources(), List.of()));
        assertStatus("CATALOG_CONFIGURATION_INVALID");
        var current = projects.findById(snapshot.projectId()).orElseThrow();
        when(projects.findById(snapshot.projectId())).thenReturn(Optional.of(new TestProject(current.id(), current.technicalKey(), current.name(), null,
                current.applicationType(), false, true, current.configurationVersion(), 1, current.createdAt(), current.updatedAt())));
        assertStatus("CATALOG_PROJECT_INACTIVE");
    }
    @Test void logicalIdentityIgnoresPhysicalHashesAndActivationButIncludesRoutes() {
        var r = snapshot.resources().getFirst();
        var changed = new ProjectRobotCatalogSnapshot(snapshot.projectId(), snapshot.configurationVersion(),
                new ProjectRobotProfile(snapshot.projectId(), snapshot.profile().catalogVersion(), snapshot.profile().testSetupKeyword(), snapshot.profile().testTeardownKeyword(), false, false),
                List.of(new ProjectRobotResource(r.id(), r.technicalKey(), r.displayName(), r.relativePath(), "a".repeat(64), r.importOrder())), snapshot.keywords());
        var codec = new PreviewCodec(new ObjectMapper());
        assertThat(codec.hash(LogicalCatalogSnapshot.from(changed))).isEqualTo(codec.hash(LogicalCatalogSnapshot.from(snapshot)));
        var different = new ProjectRobotCatalogSnapshot(snapshot.projectId(), snapshot.configurationVersion() + 1, snapshot.profile(), snapshot.resources(), snapshot.keywords());
        assertThat(codec.hash(LogicalCatalogSnapshot.from(different))).isNotEqualTo(codec.hash(LogicalCatalogSnapshot.from(snapshot)));
    }
    void assertStatus(String status) {
        assertThatThrownBy(() -> service.loadRequiredForDesign(snapshot.projectId())).isInstanceOfSatisfying(ProjectRobotCatalogUnavailableException.class,
                e -> assertThat(e.catalogEligibilityStatus()).isEqualTo(status));
    }
}
