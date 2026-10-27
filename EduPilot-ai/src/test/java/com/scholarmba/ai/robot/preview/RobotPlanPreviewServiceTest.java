package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.catalog.certification.CertificationRepository;
import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import com.scholarmba.ai.robot.specification.*;
import org.junit.jupiter.api.*;
import java.time.*;
import java.util.*;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class RobotPlanPreviewServiceTest {
    final CurrentActorProvider actors = () -> ACTOR;
    final ProjectAuthorizationService permissions = mock(ProjectAuthorizationService.class);
    final PreviewValidationService validation = mock(PreviewValidationService.class);
    final RobotPlanPreviewRepository repository = mock(RobotPlanPreviewRepository.class);
    final CertificationRepository certifications = mock(CertificationRepository.class);
    RobotPlanPreviewService service;
    TestSpecificationAnalysisService.AnalysisEvidence analysis(boolean allowed) {
        var response = new TestSpecificationResponse(PROJECT, 1, null, List.of(), List.of(), allowed, "COMPLETE", "MAPPED",
                List.of(), List.of(), false, 0, List.of(), 0, "MAPPED", List.of(), ASSEMBLY);
        return new TestSpecificationAnalysisService.AnalysisEvidence(response, REQUEST, UNDERSTANDING, VALIDATION, CATALOG);
    }
    @BeforeEach void setup() {
        service = new RobotPlanPreviewService(actors, permissions, validation, repository, certifications, CODEC, Duration.ofMinutes(10));
        when(validation.catalog(PROJECT)).thenReturn(CATALOG);
        when(certifications.findLatest(PROJECT, 1)).thenReturn(Optional.of(new CertificationRepository.StoredCertification(PROJECT, 1,
                "b".repeat(64), "nonce", "{}", Instant.now(), Instant.now().plusSeconds(900), "a".repeat(64))));
    }
    @Test void storesCanonicalCompleteServerEvidenceWithTenMinuteExpiry() {
        var result = service.store(PROJECT, analysis(true));
        var captured = org.mockito.ArgumentCaptor.forClass(PreviewEvidence.class);
        verify(repository).insert(captured.capture(), anyString(), anyString());
        var e = captured.getValue();
        assertThat(e.actor()).isEqualTo(ACTOR);
        assertThat(Duration.between(e.createdAt(), result.expiresAt())).isEqualTo(Duration.ofMinutes(10));
        assertThat(result.previewId()).isEqualTo(e.id());
        assertThat(CODEC.decode(CODEC.encode(e), PreviewEvidence.class)).isEqualTo(e);
        var order = inOrder(validation, repository); order.verify(validation).lock(PROJECT); order.verify(validation).catalog(PROJECT);
        order.verify(validation).validate(e, CATALOG); order.verify(validation).catalog(PROJECT); order.verify(repository).insert(eq(e), eq(CODEC.encode(e)), eq(CODEC.hash(e)));
    }
    @Test void configurableTtl() {
        service = new RobotPlanPreviewService(actors, permissions, validation, repository, certifications, CODEC, Duration.ofSeconds(30));
        var result = service.store(PROJECT, analysis(true)); assertThat(result.expiresAt()).isBefore(Instant.now().plusSeconds(31));
    }
    @Test void incompleteNeverStored() { assertThatThrownBy(() -> service.store(PROJECT, analysis(false))).hasMessage("PREVIEW_NOT_ASSEMBLED"); verifyNoInteractions(repository, validation); }
    @Test void v4RecheckedAfterAnalysisAndBeforeInsert() {
        when(validation.catalog(PROJECT)).thenThrow(new ProjectRobotCatalogUnavailableException("expired", "CATALOG_CERTIFICATION_EXPIRED"));
        assertThatThrownBy(() -> service.store(PROJECT, analysis(true))).isInstanceOf(ProjectRobotCatalogUnavailableException.class);
        verifyNoInteractions(repository);
    }
    @Test void changedContextNotStored() {
        doThrow(new PreviewException(409, "PREVIEW_VERSION_MISMATCH")).when(validation).validate(any(), any());
        assertThatThrownBy(() -> service.store(PROJECT, analysis(true))).hasMessage("PREVIEW_VERSION_MISMATCH"); verifyNoInteractions(repository);
    }
    @Test void invalidTtlRejected() { assertThatThrownBy(() -> new RobotPlanPreviewService(actors, permissions, validation, repository, certifications, CODEC, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class); }
}
