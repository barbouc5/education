package com.scholarmba.ai.robot.catalog.admin.controller;

import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.catalog.project.DesignCatalogService;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import com.scholarmba.ai.robot.preview.PreviewException;
import com.scholarmba.ai.robot.specification.DeterministicCapabilityExceptionHandler;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class DesignCatalogEligibilityControllerTest {
    @Test void returnsLogicalAdmissionAndPreservesObsoleteDiagnosisWithoutTechnicalChecks() throws Exception {
        var catalogs = mock(DesignCatalogService.class);
        var actor = new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.SIMULATED);
        var permissions = mock(ProjectAuthorizationService.class);
        var catalog = RobotTestFixtures.catalogSnapshot();
        var project = catalog.projectId();
        var mvc = MockMvcBuilders.standaloneSetup(new DesignCatalogEligibilityController(catalogs, () -> actor, permissions))
                .setControllerAdvice(new DeterministicCapabilityExceptionHandler()).build();
        when(catalogs.loadRequiredForDesign(project)).thenReturn(catalog);
        var url = "/api/test-projects/" + project + "/robot-catalog/design-eligibility";
        mvc.perform(get(url)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DESIGN_READY"))
                .andExpect(jsonPath("$.eligible").value(true));
        when(catalogs.loadRequiredForDesign(project)).thenThrow(new ProjectRobotCatalogUnavailableException("Version obsolète", "CATALOG_VALIDATION_OBSOLETE", 2L));
        mvc.perform(get(url)).andExpect(status().isConflict()).andExpect(jsonPath("$.status").value("CATALOG_VALIDATION_OBSOLETE"))
                .andExpect(jsonPath("$.configurationVersion").value(2));
        doThrow(new PreviewException(403, "PROJECT_PERMISSION_DENIED")).when(permissions).require(actor, project, ProjectAuthorizationService.Permission.PROJECT_ACCESS);
        clearInvocations(catalogs);
        mvc.perform(get(url)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PROJECT_PERMISSION_DENIED"));
        verifyNoInteractions(catalogs);
    }
}
