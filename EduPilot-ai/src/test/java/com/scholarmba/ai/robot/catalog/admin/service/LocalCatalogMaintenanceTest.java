package com.scholarmba.ai.robot.catalog.admin.service;

import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import com.scholarmba.ai.robot.catalog.certification.CertificationRepository;
import com.scholarmba.ai.robot.catalog.admin.dto.LocalCatalogPreparationResponse;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class LocalCatalogMaintenanceTest {
    final UUID project = UUID.fromString("00000000-0000-0000-0000-000000000001");
    final ProjectRobotCatalogService catalog = mock(ProjectRobotCatalogService.class);
    final LocalDemoCatalogPreparationService preparation = mock(LocalDemoCatalogPreparationService.class);
    final CertificationRepository certifications = mock(CertificationRepository.class);
    LocalCatalogMaintenance maintenance() {
        var env = new MockEnvironment(); env.setActiveProfiles("local");
        return new LocalCatalogMaintenance(catalog, preparation, mock(JdbcTemplate.class), certifications, env);
    }
    @Test void eligibleCertificationIsReusedWithoutRunnerOrWrite() {
        assertThat(maintenance().maintain()).isEqualTo("REUSED");
        verifyNoInteractions(preparation, certifications);
    }
    @ParameterizedTest @ValueSource(strings={"CATALOG_CERTIFICATION_MISSING", "CATALOG_CERTIFICATION_EXPIRED"})
    void renewalUsesRealPreparationAndRechecksAdmission(String status) {
        when(catalog.loadRequiredForGeneration(project)).thenThrow(new ProjectRobotCatalogUnavailableException("refused", status, 1L)).thenReturn(null);
        when(preparation.prepare(project)).thenReturn(new LocalCatalogPreparationResponse(project, 1, "READY", false, List.of(), null, null, null, null));
        assertThat(maintenance().maintain()).isEqualTo("CERTIFIED");
        verify(preparation).prepare(project); verify(catalog, times(2)).loadRequiredForGeneration(project);
    }
    @ParameterizedTest @ValueSource(strings={"CATALOG_ATTESTATION_INVALID", "CATALOG_MANIFEST_MISMATCH", "CATALOG_PHYSICAL_PROOF_MISMATCH", "CATALOG_CERTIFICATION_VERSION_MISMATCH"})
    void incompatibleOrInvalidProofsRequireReview(String status) {
        when(catalog.loadRequiredForGeneration(project)).thenThrow(new ProjectRobotCatalogUnavailableException("refused", status, 1L));
        assertThat(maintenance().maintain()).isEqualTo("REVIEW_REQUIRED"); verifyNoInteractions(preparation);
    }
    @Test void physicalFailureNeverProducesReady() {
        when(catalog.loadRequiredForGeneration(project)).thenThrow(new ProjectRobotCatalogUnavailableException("refused", "CATALOG_CERTIFICATION_EXPIRED", 1L));
        when(preparation.prepare(project)).thenReturn(new LocalCatalogPreparationResponse(project, 1, "BLOCKED", false, List.of(), "RUNNER_UNAVAILABLE", null, null, null));
        assertThat(maintenance().maintain()).isEqualTo("PHYSICAL_CERTIFICATION_BLOCKED");
    }
}
