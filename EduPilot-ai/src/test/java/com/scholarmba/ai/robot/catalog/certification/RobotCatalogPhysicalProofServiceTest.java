package com.scholarmba.ai.robot.catalog.certification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotProfile;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotResource;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotCatalogAdminWriteRepository;
import com.scholarmba.ai.robot.catalog.admin.service.ProjectRobotCatalogAdminReadService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RobotCatalogPhysicalProofServiceTest {
    private final UUID project = UUID.fromString("00000000-0000-0000-0000-000000004243");
    private final UUID resource = UUID.fromString("00000000-0000-0000-0000-000000004244");
    private ProjectRobotCatalogAdminReadService read;
    private CertificationRepository certifications;
    private CertificationVerifier verifier;
    private RobotCatalogAdminWriteRepository writes;
    private RobotCatalogPhysicalProofService service;

    @BeforeEach void setUp() {
        read = mock(ProjectRobotCatalogAdminReadService.class); certifications = mock(CertificationRepository.class);
        verifier = mock(CertificationVerifier.class); writes = mock(RobotCatalogAdminWriteRepository.class);
        TransactionTemplate tx = mock(TransactionTemplate.class);
        doAnswer(invocation -> { invocation.<java.util.function.Consumer<org.springframework.transaction.TransactionStatus>>getArgument(0)
                .accept(mock(org.springframework.transaction.TransactionStatus.class)); return null; }).when(tx).executeWithoutResult(any());
        service = new RobotCatalogPhysicalProofService(read, certifications, verifier, writes, tx, new ObjectMapper());
        when(writes.lockProjectVersion(project)).thenReturn(Optional.of(7L));
        when(read.load(project)).thenReturn(view());
        when(verifier.hash(any())).thenReturn("a".repeat(64));
    }

    @Test void appliesOnlyAStoredCurrentProofAndNeverActivatesCatalog() throws Exception {
        RunnerCertification attestation = attestation(7, "a".repeat(64));
        when(certifications.findCurrent(project, 7)).thenReturn(Optional.of(new CertificationRepository.StoredCertification(
                "a".repeat(64), attestation.nonce(), new ObjectMapper().findAndRegisterModules().writeValueAsString(attestation), attestation.expiresAt())));
        when(writes.recordPhysicalProof(resource, "b".repeat(64))).thenReturn(true);

        service.apply(project, 7);

        verify(writes).recordPhysicalProof(resource, "b".repeat(64));
        verify(writes, never()).activate(any());
    }

    @Test void rejectsAnAttestationForAnOlderConfigurationWithoutWritingProof() {
        when(certifications.findCurrent(project, 7)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.apply(project, 7)).isInstanceOf(CertificationException.class)
                .extracting("code").isEqualTo("CURRENT_CERTIFICATION_NOT_FOUND");
        verify(writes, never()).recordPhysicalProof(any(), any());
    }

    @Test void refusesChangingProofUsedByAnotherActiveProject() throws Exception {
        var current = view();
        when(read.load(project)).thenReturn(new ProjectRobotCatalogAdminView(project, 7, false, current.profile(),
                List.of(new AdminRobotResource(resource, "common", "Common", "common.robot", "a".repeat(64),
                        Instant.now(), true, true, true, 0)), List.of()));
        var report = attestation(7, "a".repeat(64));
        when(certifications.findCurrent(project, 7)).thenReturn(Optional.of(new CertificationRepository.StoredCertification(
                "a".repeat(64), report.nonce(), new ObjectMapper().findAndRegisterModules().writeValueAsString(report), report.expiresAt())));
        when(writes.lockOtherActiveProjectsUsingResource(project, resource)).thenReturn(List.of(UUID.randomUUID()));
        assertThatThrownBy(() -> service.apply(project, 7)).isInstanceOf(CertificationException.class)
                .extracting("code").isEqualTo("RESOURCE_SHARED_BY_ACTIVE_CATALOG");
        verify(writes, never()).recordPhysicalProof(any(), any());
    }

    @Test void preservesOtherProjectsWhenSharedResourceHashIsUnchanged() throws Exception {
        var current = view();
        when(read.load(project)).thenReturn(new ProjectRobotCatalogAdminView(project, 7, false, current.profile(),
                List.of(new AdminRobotResource(resource, "common", "Common", "common.robot", "b".repeat(64),
                        Instant.now(), true, true, true, 0)), List.of()));
        var report = attestation(7, "a".repeat(64));
        when(certifications.findCurrent(project, 7)).thenReturn(Optional.of(new CertificationRepository.StoredCertification(
                "a".repeat(64), report.nonce(), new ObjectMapper().findAndRegisterModules().writeValueAsString(report), report.expiresAt())));
        when(writes.recordPhysicalProof(resource, "b".repeat(64))).thenReturn(true);
        service.apply(project, 7);
        verify(writes).recordPhysicalProof(resource, "b".repeat(64));
        verify(writes, never()).lockOtherActiveProjectsUsingResource(any(), any());
    }

    private ProjectRobotCatalogAdminView view() {
        return new ProjectRobotCatalogAdminView(project, 7, false,
                new AdminRobotProfile(project, "1.0", "Ouvrir", "Fermer", false, true, 7L, Instant.now(), null),
                List.of(new AdminRobotResource(resource, "common", "Common", "common.robot", null, null, true, true, true, 0)), List.of());
    }

    private RunnerCertification attestation(long version, String manifestHash) {
        return new RunnerCertification(project, version, manifestHash, "runner", "1", "digest", Instant.now(),
                Instant.now().plusSeconds(300), "nonce", List.of(new RunnerCertification.Resource("common.robot", "b".repeat(64))),
                List.of(), "key", "signature");
    }
}
