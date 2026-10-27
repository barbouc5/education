package com.scholarmba.ai.robot.catalog.admin.repository;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class RobotCatalogAdminWriteRepositoryTest {
    @Test
    void logicalValidationPreservesActivationColumns() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        RobotCatalogAdminWriteRepository repository = new RobotCatalogAdminWriteRepository(jdbc);
        UUID projectId = UUID.randomUUID();
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);

        repository.markValidated(projectId, 7);

        verify(jdbc).update(sql.capture(), eq(7L), eq(projectId));
        assertThat(sql.getValue())
                .contains("design_enabled = TRUE", "validated_configuration_version = ?", "validated_at = CURRENT_TIMESTAMP")
                .doesNotContain("catalog_configured", "resources_configured", "activated_at");
    }

    @Test
    void clearingPhysicalProofNeverTouchesCatalogLifecycleColumns() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        RobotCatalogAdminWriteRepository repository = new RobotCatalogAdminWriteRepository(jdbc);
        UUID resourceId = UUID.randomUUID();
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);

        repository.clearPhysicalProof(resourceId);

        verify(jdbc).update(sql.capture(), eq(resourceId));
        assertThat(sql.getValue()).contains("sha256 = NULL", "physical_verified_at = NULL")
                .doesNotContain("catalog_configured", "resources_configured", "activated_at");
    }    @Test void deactivationAndMutationsDisableLogicalAdmission() {
        var jdbc = mock(JdbcTemplate.class);
        var repository = new RobotCatalogAdminWriteRepository(jdbc);
        var project = UUID.randomUUID();
        repository.deactivate(project);
        repository.invalidate(project, false);
        var sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), eq(project));
        assertThat(sql.getValue()).contains("design_enabled = FALSE");
        verify(jdbc).update(sql.capture(), eq(false), eq(project));
        assertThat(sql.getValue()).contains("design_enabled = FALSE", "validated_configuration_version = NULL");
    }

}
