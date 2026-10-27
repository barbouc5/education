package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.catalog.certification.CertificationRepository;
import com.scholarmba.ai.robot.specification.TestSpecificationAnalysisService.AnalysisEvidence;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.*;

@Service
public class RobotPlanPreviewService {
    private final CurrentActorProvider actors;
    private final ProjectAuthorizationService permissions;
    private final PreviewValidationService validation;
    private final RobotPlanPreviewRepository previews;
    private final CertificationRepository certifications;
    private final PreviewCodec codec;
    private final Duration ttl;

    public RobotPlanPreviewService(CurrentActorProvider actors, ProjectAuthorizationService permissions,
            PreviewValidationService validation, RobotPlanPreviewRepository previews,
            CertificationRepository certifications, PreviewCodec codec,
            @Value("${edupilot.robot.preview.ttl:PT10M}") Duration ttl) {
        if (ttl.isNegative() || ttl.isZero() || ttl.compareTo(Duration.ofDays(1)) > 0)
            throw new IllegalArgumentException("Preview TTL must be positive and at most one day");
        this.actors = actors; this.permissions = permissions; this.validation = validation;
        this.previews = previews; this.certifications = certifications; this.codec = codec; this.ttl = ttl;
    }

    public ActorIdentity authorize(UUID projectId) {
        var actor = actors.currentActor();
        permissions.require(actor, projectId, PROJECT_ACCESS);
        permissions.require(actor, projectId, CREATE_DRAFT);
        return actor;
    }

    @Transactional
    public PreviewReceipt store(UUID projectId, AnalysisEvidence analysis) {
        var actor = authorize(projectId);
        if (!analysis.response().generationAllowed()) {
            if (coherentRefusal(projectId, analysis))
                throw new RobotPlanPreviewNotAssembledException(RobotPlanPreviewAnalysis.from(analysis),
                        analysis.response().robotPlanAssembly());
            // Internal inconsistencies and proof-validation errors keep the generic historical contract.
            throw new PreviewException(409, "PREVIEW_NOT_ASSEMBLED");
        }
        validation.lock(projectId);
        var catalog = validation.catalog(projectId); // V4 rechecked after the potentially long model call.
        var certification = certifications.findLatest(projectId, catalog.configurationVersion())
                .orElseThrow(() -> new PreviewException(409, "PREVIEW_CERTIFICATION_MISSING"));
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var evidence = new PreviewEvidence(1, UUID.randomUUID(), projectId, actor, now,
                now.plus(ttl).truncatedTo(ChronoUnit.MICROS), analysis.request(), analysis.understanding(), analysis.validation(),
                analysis.response().robotPlanAssembly(), codec.hash(analysis.catalog()), certification.attestationHash());
        validation.validate(evidence, catalog);
        validation.catalog(projectId);
        if (!evidence.expiresAt().isAfter(Instant.now())) throw new PreviewException(410, "PREVIEW_EXPIRED");
        previews.insert(evidence, codec.encode(evidence), codec.hash(evidence));
        return new PreviewReceipt(evidence.id(), evidence.expiresAt(), evidence.assembly(),
                RobotPlanPreviewAnalysis.from(analysis));
    }

    private static boolean coherentRefusal(UUID project, AnalysisEvidence evidence) {
        var r = evidence.response();
        var a = r.robotPlanAssembly();
        return evidence.understanding() != null && evidence.validation() != null && evidence.catalog() != null
                && project.equals(r.projectId()) && project.equals(evidence.catalog().projectId())
                && a != null && a.status() == com.scholarmba.ai.robot.specification.RobotPlanAssemblyStatus.NOT_ASSEMBLED
                && project.equals(a.projectId()) && a.plan() == null && a.traces().isEmpty()
                && a.catalogConfigurationVersion() == r.catalogConfigurationVersion()
                && a.catalogConfigurationVersion() == evidence.catalog().configurationVersion()
                && java.util.Objects.equals(r.understandingStatus(), evidence.validation().status())
                && r.understandingStatus() != null && r.mappingStatus() != null && r.mappingDiagnosticStatus() != null;
    }

    public record PreviewReceipt(UUID previewId, Instant expiresAt,
            com.scholarmba.ai.robot.specification.RobotPlanAssemblyResult robotPlanAssembly,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            RobotPlanPreviewAnalysis analysis) {
        public PreviewReceipt(UUID previewId, Instant expiresAt,
                com.scholarmba.ai.robot.specification.RobotPlanAssemblyResult assembly) {
            this(previewId, expiresAt, assembly, null);
        }
    }
}
