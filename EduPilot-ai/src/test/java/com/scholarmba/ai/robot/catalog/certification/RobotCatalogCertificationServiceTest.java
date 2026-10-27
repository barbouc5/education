package com.scholarmba.ai.robot.catalog.certification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeyword;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotKeywordArgument;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotProfile;
import com.scholarmba.ai.robot.catalog.admin.model.AdminRobotResource;
import com.scholarmba.ai.robot.catalog.admin.model.ProjectRobotCatalogAdminView;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotCatalogAdminWriteRepository;
import com.scholarmba.ai.robot.catalog.admin.service.ProjectRobotCatalogAdminReadService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class RobotCatalogCertificationServiceTest {
    private final UUID projectId = UUID.fromString("00000000-0000-0000-0000-000000004201");
    private ProjectRobotCatalogAdminReadService read;
    private RunnerCertificationClient client;
    private CertificationVerifier verifier;
    private CertificationRepository repository;
    private RobotCatalogAdminWriteRepository locks;
    private TransactionTemplate transaction;
    private RobotCatalogCertificationService service;
    private ProjectRobotCatalogAdminView view;

    @BeforeEach void setUp() {
        read = mock(ProjectRobotCatalogAdminReadService.class);
        client = mock(RunnerCertificationClient.class);
        verifier = mock(CertificationVerifier.class);
        repository = mock(CertificationRepository.class);
        locks = mock(RobotCatalogAdminWriteRepository.class);
        transaction = mock(TransactionTemplate.class);
        doAnswer(invocation -> {
            invocation.<java.util.function.Consumer<org.springframework.transaction.TransactionStatus>>getArgument(0)
                    .accept(mock(org.springframework.transaction.TransactionStatus.class));
            return null;
        }).when(transaction).executeWithoutResult(any());
        service = new RobotCatalogCertificationService(read, client, verifier, repository, locks, new ObjectMapper(), transaction);
        view = view(7);
        when(read.load(projectId)).thenReturn(view);
        when(verifier.hash(any())).thenReturn("a".repeat(64));
        when(locks.lockProjectVersion(projectId)).thenReturn(Optional.of(7L));
        when(client.certify(eq(projectId), eq(7L), any(), any())).thenAnswer(call -> attestation(
                (String) call.getArgument(2), 7));
    }

    @Test void persistsOnlyVerifiedCurrentCatalog() {
        service.certify(projectId, 7);
        verify(repository).insert(any(), eq(projectId), eq(7L), eq("a".repeat(64)), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any());
        verify(locks).lockProjectVersion(projectId);
    }

    @Test void rejectsConcurrentCatalogChangeBeforeInsertion() {
        when(locks.lockProjectVersion(projectId)).thenReturn(Optional.of(8L));
        assertCode(() -> service.certify(projectId, 7), "CONFIGURATION_VERSION_CONFLICT");
        verifyNoInteractions(repository);
    }

    @Test void rejectsReplayAndDoesNotTurnItIntoAnActivation() {
        doThrow(new DataIntegrityViolationException("duplicate nonce")).when(repository).insert(any(), any(), anyLong(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any());
        assertCode(() -> service.certify(projectId, 7), "CERTIFICATION_REPLAY");
        verify(repository).insert(any(), any(), anyLong(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        verifyNoMoreInteractions(repository);
    }

    @Test void preservesPersistenceFailureCodeForUnexpectedJdbcErrors() {
        doThrow(new IllegalStateException("database failure")).when(repository).insert(any(), any(), anyLong(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any());

        assertCode(() -> service.certify(projectId, 7), "CERTIFICATION_PERSISTENCE_FAILED");
    }

    @Test void rejectsInvalidRunnerReportBeforeDatabaseWork() {
        when(client.certify(eq(projectId), eq(7L), any(), any())).thenAnswer(call -> new RunnerCertification(projectId, 7,
                "a".repeat(64), "runner", "v1", "digest", Instant.now(), Instant.now().plusSeconds(60),
                (String) call.getArgument(2), List.of(new RunnerCertification.Resource("common.robot", "a".repeat(64))),
                List.of(new RunnerCertification.Keyword("Aller", false, List.of("path"))), "key", "signature"));
        assertCode(() -> service.certify(projectId, 7), "RUNNER_REPORT_INVALID");
        verifyNoInteractions(repository, locks);
    }

    @Test void rejectsNullResourcesAsAnInvalidPhysicalReport() {
        when(client.certify(eq(projectId), eq(7L), any(), any())).thenAnswer(call -> {
            RunnerCertification valid = attestation((String) call.getArgument(2), 7);
            return new RunnerCertification(valid.projectId(), valid.configurationVersion(), valid.manifestHash(),
                    valid.runnerId(), valid.verifierVersion(), valid.imageDigest(), valid.verifiedAt(), valid.expiresAt(),
                    valid.nonce(), null, valid.keywords(), valid.keyId(), valid.signature());
        });
        assertCode(() -> service.certify(projectId, 7), "RUNNER_REPORT_INVALID");
        verifyNoInteractions(repository, locks);
    }

    @Test void rejectsNullKeywordsAsAnInvalidPhysicalReport() {
        when(client.certify(eq(projectId), eq(7L), any(), any())).thenAnswer(call -> {
            RunnerCertification valid = attestation((String) call.getArgument(2), 7);
            return new RunnerCertification(valid.projectId(), valid.configurationVersion(), valid.manifestHash(),
                    valid.runnerId(), valid.verifierVersion(), valid.imageDigest(), valid.verifiedAt(), valid.expiresAt(),
                    valid.nonce(), valid.resources(), null, valid.keyId(), valid.signature());
        });
        assertCode(() -> service.certify(projectId, 7), "RUNNER_REPORT_INVALID");
        verifyNoInteractions(repository, locks);
    }

    @Test void rejectsPresentButNotFoundKeywordAsAnInvalidPhysicalReport() {
        when(client.certify(eq(projectId), eq(7L), any(), any())).thenAnswer(call -> {
            RunnerCertification valid = attestation((String) call.getArgument(2), 7);
            return new RunnerCertification(valid.projectId(), valid.configurationVersion(), valid.manifestHash(),
                    valid.runnerId(), valid.verifierVersion(), valid.imageDigest(), valid.verifiedAt(), valid.expiresAt(),
                    valid.nonce(), valid.resources(), List.of(new RunnerCertification.Keyword("Aller", false, List.of("path"))),
                    valid.keyId(), valid.signature());
        });
        assertCode(() -> service.certify(projectId, 7), "RUNNER_REPORT_INVALID");
        verifyNoInteractions(repository, locks);
    }

    @Test void preservesCryptographicRejectionForMalformedUnsignedReport() {
        doThrow(new CertificationVerifier.CertificationRejected()).when(verifier).verify(any(), eq(projectId), eq(7L), any(), any());
        when(client.certify(eq(projectId), eq(7L), any(), any())).thenAnswer(call -> {
            RunnerCertification valid = attestation((String) call.getArgument(2), 7);
            return new RunnerCertification(valid.projectId(), valid.configurationVersion(), valid.manifestHash(),
                    valid.runnerId(), valid.verifierVersion(), valid.imageDigest(), valid.verifiedAt(), valid.expiresAt(),
                    valid.nonce(), null, valid.keywords(), valid.keyId(), valid.signature());
        });
        assertCode(() -> service.certify(projectId, 7), "ATTESTATION_INVALID");
        verifyNoInteractions(repository, locks);
    }

    private ProjectRobotCatalogAdminView view(long version) {
        return new ProjectRobotCatalogAdminView(projectId, version, false,
                new AdminRobotProfile(projectId, "1.0", "setup", "teardown", false, true, null, null, null),
                List.of(new AdminRobotResource(UUID.randomUUID(), "common", "Common", "common.robot", null, null,
                        true, true, true, 0)),
                List.of(new AdminRobotKeyword(UUID.randomUUID(), projectId, UUID.randomUUID(), "Aller", "aller", null,
                        true, 0, List.of(new AdminRobotKeywordArgument(UUID.randomUUID(), 0, "path", "TEXT", 100, true, List.of())))));
    }

    private RunnerCertification attestation(String nonce, long version) {
        return new RunnerCertification(projectId, version, "a".repeat(64), "runner", "v1", "digest", Instant.now(),
                Instant.now().plusSeconds(60), nonce, List.of(new RunnerCertification.Resource("common.robot", "a".repeat(64))),
                List.of(new RunnerCertification.Keyword("Aller", true, List.of("path"))), "key", "signature");
    }

    private void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String code) {
        assertThatThrownBy(call).isInstanceOf(CertificationException.class).extracting("code").isEqualTo(code);
    }
}
