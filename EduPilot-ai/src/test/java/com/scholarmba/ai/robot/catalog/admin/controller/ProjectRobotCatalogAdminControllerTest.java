package com.scholarmba.ai.robot.catalog.admin.controller;

import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.robot.catalog.admin.dto.CatalogValidationIssueResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.CatalogValidationResponse;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import com.scholarmba.ai.robot.catalog.admin.dto.ProjectRobotCatalogAdminResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotKeywordAdminResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotProfileAdminResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.RobotResourceAdminResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.CatalogMutationResponse;
import com.scholarmba.ai.robot.catalog.admin.dto.CatalogValidationMutationResponse;
import com.scholarmba.ai.robot.catalog.admin.model.RobotCatalogAdminException;
import com.scholarmba.ai.robot.catalog.admin.model.RobotCatalogItemNotFoundException;
import com.scholarmba.ai.robot.catalog.admin.service.ProjectRobotCatalogAdminReadService;
import com.scholarmba.ai.robot.catalog.admin.service.ProjectRobotCatalogValidationService;
import com.scholarmba.ai.robot.catalog.admin.service.ProjectRobotCatalogAdminService;
import com.scholarmba.ai.robot.catalog.certification.RobotCatalogCertificationService;
import com.scholarmba.ai.robot.catalog.certification.RobotCatalogPhysicalProofService;
import com.scholarmba.ai.project.security.AdminMutationFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class ProjectRobotCatalogAdminControllerTest {
    private final UUID projectId = UUID.randomUUID();
    private final UUID keywordId = UUID.randomUUID();
    private final ProjectRobotCatalogAdminReadService reads = mock(ProjectRobotCatalogAdminReadService.class);
    private final ProjectRobotCatalogValidationService validation = mock(ProjectRobotCatalogValidationService.class);
    private final ProjectRobotCatalogAdminService admin = mock(ProjectRobotCatalogAdminService.class);
    private final RobotCatalogCertificationService certification = mock(RobotCatalogCertificationService.class);
    private final RobotCatalogPhysicalProofService physicalProof = mock(RobotCatalogPhysicalProofService.class);
    private final ProjectRobotCatalogService generationCatalog = mock(ProjectRobotCatalogService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = standaloneSetup(new ProjectRobotCatalogAdminController(reads, validation, admin, certification,
                        physicalProof, generationCatalog))
                .setControllerAdvice(new ProjectRobotCatalogAdminExceptionHandler()).build();
    }

    @Test
    void eligibilityReturnsCurrentVersionWithoutInvokingMutationServices() throws Exception {
        ProjectRobotCatalogSnapshot snapshot = mock(ProjectRobotCatalogSnapshot.class);
        when(snapshot.configurationVersion()).thenReturn(16L);
        when(generationCatalog.loadRequiredForGeneration(projectId)).thenReturn(snapshot);

        mvc.perform(get("/api/test-projects/{projectId}/robot-catalog/eligibility", projectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.projectId").value(projectId.toString()))
                .andExpect(jsonPath("$.configurationVersion").value(16))
                .andExpect(jsonPath("$.eligible").value(true))
                .andExpect(jsonPath("$.status").value("ELIGIBLE"))
                .andExpect(jsonPath("$.message").isNotEmpty());

        verify(generationCatalog).loadRequiredForGeneration(projectId);
        verifyNoInteractions(admin, certification, physicalProof);
    }

    @Test
    void eligibilityReturnsConflictAndExactV4RefusalStatus() throws Exception {
        when(generationCatalog.loadRequiredForGeneration(projectId)).thenThrow(
                new ProjectRobotCatalogUnavailableException("La certification V4 est expirée",
                        "CATALOG_CERTIFICATION_EXPIRED", 16L));

        mvc.perform(get("/api/test-projects/{projectId}/robot-catalog/eligibility", projectId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.projectId").value(projectId.toString()))
                .andExpect(jsonPath("$.configurationVersion").value(16))
                .andExpect(jsonPath("$.eligible").value(false))
                .andExpect(jsonPath("$.status").value("CATALOG_CERTIFICATION_EXPIRED"))
                .andExpect(jsonPath("$.message").value("La certification V4 est expirée"));
    }

    @Test
    void eligibilityDoesNotConvertMissingProjectOrUnexpectedFailureToIneligible() throws Exception {
        when(generationCatalog.loadRequiredForGeneration(projectId)).thenThrow(new ProjectNotFoundException());
        mvc.perform(get("/api/test-projects/{projectId}/robot-catalog/eligibility", projectId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PROJECT_NOT_FOUND"));

        org.mockito.Mockito.doThrow(new IllegalStateException("database"))
                .when(generationCatalog).loadRequiredForGeneration(projectId);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> mvc.perform(
                        get("/api/test-projects/{projectId}/robot-catalog/eligibility", projectId)))
                .hasRootCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    void exposesCompleteCatalogContract() throws Exception {
        when(reads.catalog(projectId)).thenReturn(new ProjectRobotCatalogAdminResponse(
                projectId, 7, "CONFIGURED", new RobotProfileAdminResponse(
                "1.0", "Ouvrir le navigateur", "Fermer le navigateur avec diagnostic", true, true),
                List.of(new RobotResourceAdminResponse(UUID.randomUUID(), "common", "Common",
                        "common.robot", null, true, true, true, 0)),
                List.of(new RobotKeywordAdminResponse(keywordId, UUID.randomUUID(),
                        "Aller a la page EduPilot", "alleralapageedupilot", null, true, 0, List.of()))));

        mvc.perform(get("/api/test-projects/{projectId}/robot-catalog", projectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.projectId").value(projectId.toString()))
                .andExpect(jsonPath("$.configurationVersion").value(7))
                .andExpect(jsonPath("$.profile.catalogConfigured").value(true))
                .andExpect(jsonPath("$.resources[0].associationActive").value(true))
                .andExpect(jsonPath("$.keywords[0].active").value(true));
    }

    @Test
    void exposesValidationIssuesAndUnverifiedChecks() throws Exception {
        when(validation.validate(projectId)).thenReturn(new CatalogValidationResponse(
                projectId, 3, false,
                List.of(new CatalogValidationIssueResponse("ERROR", "PROFILE_MISSING", "profile", "Absent")),
                List.of(new CatalogValidationIssueResponse("WARNING", "RESOURCE_INACTIVE", "resources[0]", "Inactive")),
                List.of("RESOURCE_PHYSICAL_EXISTENCE")));

        mvc.perform(get("/api/test-projects/{projectId}/robot-catalog/validation", projectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.errors[0].code").value("PROFILE_MISSING"))
                .andExpect(jsonPath("$.warnings[0].severity").value("WARNING"))
                .andExpect(jsonPath("$.unverifiedChecks[0]").value("RESOURCE_PHYSICAL_EXISTENCE"));
    }

    @Test
    void rejectsUnknownProjectAndForeignKeywordWithoutLeakingOwnership() throws Exception {
        UUID unknown = UUID.randomUUID();
        when(reads.catalog(unknown)).thenThrow(new ProjectNotFoundException());
        when(reads.keyword(projectId, keywordId)).thenThrow(new RobotCatalogItemNotFoundException());

        mvc.perform(get("/api/test-projects/{projectId}/robot-catalog", unknown))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PROJECT_NOT_FOUND"));
        mvc.perform(get("/api/test-projects/{projectId}/robot-catalog/keywords/{keywordId}", projectId, keywordId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ROBOT_KEYWORD_NOT_FOUND"));
    }

    @Test
    void exposesApprovedResourceAssociationState() throws Exception {
        when(reads.approvedResources(projectId)).thenReturn(List.of(new RobotResourceAdminResponse(
                UUID.randomUUID(), "common", "Common", "common.robot", null,
                true, false, null, null)));

        mvc.perform(get("/api/test-projects/{projectId}/robot-catalog/approved-resources", projectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].technicalKey").value("common"))
                .andExpect(jsonPath("$[0].associated").value(false));
    }

    @Test
    void exposesKeywordDetailOnlyThroughProjectScopedLookup() throws Exception {
        when(reads.keyword(projectId, keywordId)).thenReturn(new RobotKeywordAdminResponse(
                keywordId, UUID.randomUUID(), "Verifier le titre", "verifierletitre", "Description",
                false, 2, List.of()));

        mvc.perform(get("/api/test-projects/{projectId}/robot-catalog/keywords/{keywordId}", projectId, keywordId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(keywordId.toString()))
                .andExpect(jsonPath("$.active").value(false));
    }

    @Test
    void createsKeywordThroughVersionedContract() throws Exception {
        when(admin.createKeyword(eq(projectId), any())).thenReturn(
                new CatalogMutationResponse(projectId, 8, "DRAFT", false));

        mvc.perform(post("/api/test-projects/{projectId}/robot-catalog/keywords", projectId)
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"resourceId":"00000000-0000-0000-0000-000000002001",
                                 "name":"Verifier la page","businessDescription":"Description",
                                 "displayOrder":3,"active":true,"arguments":[],
                                 "expectedConfigurationVersion":7}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.configurationVersion").value(8))
                .andExpect(jsonPath("$.state").value("DRAFT"));
    }

    @Test
    void exposesVersionedResourceContentChangeMutation() throws Exception {
        UUID resourceId = UUID.randomUUID();
        when(admin.resourceContentChanged(eq(projectId), eq(resourceId), any())).thenReturn(
                new CatalogMutationResponse(projectId, 4, "DRAFT", false));

        mvc.perform(post("/api/test-projects/{projectId}/robot-catalog/resources/{resourceId}/content-change",
                        projectId, resourceId)
                        .contentType(APPLICATION_JSON)
                        .content("{\"expectedConfigurationVersion\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configurationVersion").value(4))
                .andExpect(jsonPath("$.state").value("DRAFT"));
    }

    @Test
    void returnsDependenciesForResourceInUseAndPhysicalActivationFailure() throws Exception {
        UUID resourceId = UUID.randomUUID();
        when(admin.dissociateResource(eq(projectId), eq(resourceId), any())).thenThrow(
                new RobotCatalogAdminException("RESOURCE_IN_USE", "Ressource utilisee", List.of("Mot cle A")));

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                        "/api/test-projects/{projectId}/robot-catalog/resources/{resourceId}", projectId, resourceId)
                        .contentType(APPLICATION_JSON).content("{\"expectedConfigurationVersion\":7}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESOURCE_IN_USE"))
                .andExpect(jsonPath("$.dependencies[0]").value("Mot cle A"));
    }

    @Test
    void validationOfHistoricalCatalogReturnsActiveWithoutVersionChange() throws Exception {
        CatalogMutationResponse catalog = new CatalogMutationResponse(projectId, 1, "ACTIVE", true);
        when(admin.validate(eq(projectId), any())).thenReturn(new CatalogValidationMutationResponse(
                catalog, new CatalogValidationResponse(projectId, 1, true, List.of(), List.of(), List.of())));

        mvc.perform(post("/api/test-projects/{projectId}/robot-catalog/validate", projectId)
                        .contentType(APPLICATION_JSON)
                        .content("{\"expectedConfigurationVersion\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.catalog.state").value("ACTIVE"))
                .andExpect(jsonPath("$.catalog.configurationVersion").value(1))
                .andExpect(jsonPath("$.catalog.robotConfigured").value(true));
    }

    @Test
    void certificationEndpointRequiresTheExistingAdminMutationToken() throws Exception {
        MockMvc protectedMvc = standaloneSetup(new ProjectRobotCatalogAdminController(reads, validation, admin,
                        certification, physicalProof, generationCatalog))
                .setControllerAdvice(new ProjectRobotCatalogAdminExceptionHandler())
                .addFilter(new AdminMutationFilter("admin-test-token")).build();
        String endpoint = "/api/test-projects/{projectId}/robot-catalog/certify";
        protectedMvc.perform(post(endpoint, projectId).contentType(APPLICATION_JSON)
                        .content("{\"expectedConfigurationVersion\":1}"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(certification);
        protectedMvc.perform(post(endpoint, projectId).header(AdminMutationFilter.HEADER, "admin-test-token")
                        .contentType(APPLICATION_JSON).content("{\"expectedConfigurationVersion\":1}"))
                .andExpect(status().isNoContent());
        verify(certification).certify(projectId, 1L);
    }
}
