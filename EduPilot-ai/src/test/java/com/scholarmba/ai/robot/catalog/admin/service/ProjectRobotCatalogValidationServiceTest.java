package com.scholarmba.ai.robot.catalog.admin.service;

import com.scholarmba.ai.robot.catalog.admin.dto.CatalogValidationResponse;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeyword;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeywordArgument;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotResource;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotProfile;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProjectRobotCatalogValidationServiceTest {
    private static final UUID PROJECT_ID = UUID.randomUUID();
    private static final UUID RESOURCE_ID = UUID.randomUUID();
    private final ProjectRobotCatalogAdminReadService reads = mock(ProjectRobotCatalogAdminReadService.class);
    private final ProjectRobotCatalogValidationService service = new ProjectRobotCatalogValidationService(reads);

    @Test
    void acceptsValidEduPilotCatalogWhileDeclaringUnverifiedPhysicalChecks() {
        when(reads.load(PROJECT_ID)).thenReturn(validView());

        CatalogValidationResponse result = service.validate(PROJECT_ID);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
        assertThat(result.warnings()).extracting("code").containsExactly("RESOURCE_SHA256_UNAVAILABLE");
        assertThat(result.unverifiedChecks()).containsExactly(
                "RESOURCE_PHYSICAL_EXISTENCE", "RESOURCE_CONTENT_SHA256", "RESOURCE_TRANSITIVE_IMPORTS");
        assertThat(result.configurationVersion()).isEqualTo(7);
    }

    @Test
    void reportsAllErrorsForAbsentCatalog() {
        when(reads.load(PROJECT_ID)).thenReturn(new ProjectRobotCatalogAdminView(
                PROJECT_ID, 1, (com.scholarmba.ai.robot.catalog.admin.model.AdminRobotProfile) null,
                List.of(), List.of()));

        CatalogValidationResponse result = service.validate(PROJECT_ID);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).extracting("code").containsExactly(
                "PROFILE_MISSING", "RESOURCE_REQUIRED", "ACTIVE_KEYWORD_REQUIRED");
    }

    @Test
    void accumulatesIndependentResourceProfileKeywordAndArgumentFailures() {
        AdminRobotResource inactive = new AdminRobotResource(
                RESOURCE_ID, "common", "Common", "../common.robot", null, false, true, false, 0);
        AdminRobotKeyword broken = new AdminRobotKeyword(
                UUID.randomUUID(), PROJECT_ID, UUID.randomUUID(), "Run  Process", "runprocess", null,
                true, 0, List.of(new AdminRobotKeywordArgument(
                UUID.randomUUID(), 1, "path", "ROUTE", 0, false, List.of())));
        when(reads.load(PROJECT_ID)).thenReturn(new ProjectRobotCatalogAdminView(
                PROJECT_ID, 4, new ProjectRobotProfile(PROJECT_ID, "", null, "Fermer", false, false),
                List.of(inactive), List.of(broken)));

        CatalogValidationResponse result = service.validate(PROJECT_ID);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).extracting("code").contains(
                "CATALOG_VERSION_INVALID", "SETUP_INVALID", "RESOURCE_PATH_INVALID", "KEYWORD_NAME_INVALID",
                "KEYWORD_RESOURCE_NOT_ASSOCIATED", "ARGUMENT_POSITION_INVALID",
                "OPTIONAL_ARGUMENT_UNSUPPORTED", "ARGUMENT_MAX_LENGTH_INVALID", "ROUTE_VALUES_REQUIRED");
        assertThat(result.warnings()).extracting("code").contains(
                "CATALOG_NOT_CONFIGURED", "RESOURCES_NOT_CONFIGURED",
                "RESOURCE_INACTIVE", "RESOURCE_SHA256_UNAVAILABLE");
    }

    @Test
    void keepsInactiveElementsVisibleButDowngradesTheirDefinitionProblemsToWarnings() {
        ProjectRobotCatalogAdminView valid = validView();
        AdminRobotKeyword inactive = new AdminRobotKeyword(
                UUID.randomUUID(), PROJECT_ID, RESOURCE_ID, "Bad  Name", "badname", null,
                false, 1, List.of(new AdminRobotKeywordArgument(
                UUID.randomUUID(), 1, "route", "ROUTE", 32, true, List.of())));
        when(reads.load(PROJECT_ID)).thenReturn(new ProjectRobotCatalogAdminView(
                PROJECT_ID, 7, valid.profile(), valid.resources(), List.of(valid.keywords().getFirst(), inactive)));

        CatalogValidationResponse result = service.validate(PROJECT_ID);

        assertThat(result.valid()).isTrue();
        assertThat(result.warnings()).extracting("code")
                .contains("KEYWORD_NAME_INVALID", "ARGUMENT_POSITION_INVALID", "ROUTE_VALUES_REQUIRED");
    }

    private ProjectRobotCatalogAdminView validView() {
        AdminRobotResource resource = new AdminRobotResource(
                RESOURCE_ID, "common", "Common", "common.robot", null, true, true, true, 0);
        AdminRobotKeyword keyword = new AdminRobotKeyword(
                UUID.randomUUID(), PROJECT_ID, RESOURCE_ID, "Aller a la page EduPilot",
                "alleralapageedupilot", null, true, 0, List.of(new AdminRobotKeywordArgument(
                UUID.randomUUID(), 0, "path", "ROUTE", 32, true, List.of("/cours", "/classes"))));
        return new ProjectRobotCatalogAdminView(PROJECT_ID, 7,
                new ProjectRobotProfile(PROJECT_ID, "1.0", "Ouvrir le navigateur",
                        "Fermer le navigateur avec diagnostic", true, true),
                List.of(resource), List.of(keyword));
    }
}
