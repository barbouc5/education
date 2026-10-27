package com.scholarmba.ai.robot.scenario.execution;

import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.robot.execution.dto.VerifiedRobotExecutionSpec;
import com.scholarmba.ai.robot.catalog.certification.CertificationProperties;
import com.scholarmba.ai.robot.catalog.certification.CertificationRepository;
import com.scholarmba.ai.robot.preview.PreviewCodec;
import com.scholarmba.ai.robot.preview.PreviewException;
import com.scholarmba.ai.robot.scenario.preparation.DeterministicScenarioVerifier;
import com.scholarmba.ai.robot.scenario.preparation.ScenarioBusinessValidationService;
import com.scholarmba.ai.robot.scenario.preparation.ScenarioPreparationRepository;
import com.scholarmba.ai.robot.scenario.preparation.ScenarioSourcePreparationService;
import com.scholarmba.ai.robot.scenario.publication.PublicationContracts;
import com.scholarmba.ai.robot.scenario.publication.ScenarioPublicationRepository;
import com.scholarmba.ai.robot.service.RobotSuiteStorage;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.EXECUTE_SCENARIO;

/** Complete deterministic admission. No external Runner call is made while its DB locks are held. */
@Service
public class ScenarioExecutionAdmissionService {
    private final DeterministicScenarioVerifier verifier;
    private final ScenarioPreparationRepository preparation;
    private final ScenarioPublicationRepository publications;
    private final RobotSuiteStorage storage;
    private final PreviewCodec codec;
    private final CertificationProperties certification;
    private final CertificationRepository certifications;

    public ScenarioExecutionAdmissionService(DeterministicScenarioVerifier verifier,
            ScenarioPreparationRepository preparation, ScenarioPublicationRepository publications,
            RobotSuiteStorage storage, PreviewCodec codec, CertificationProperties certification,
            CertificationRepository certifications) {
        this.verifier = verifier;
        this.preparation = preparation;
        this.publications = publications;
        this.storage = storage;
        this.codec = codec;
        this.certification = certification;
        this.certifications = certifications;
    }

    @Transactional
    public Admission admit(UUID projectId, UUID scenarioId, UUID versionId) {
        verifier.authorize(projectId, EXECUTE_SCENARIO);
        var verified = verifier.verifyPublished(projectId, scenarioId, versionId);
        var version = verified.version();
        byte[] source = version.robotSource() == null ? new byte[0] : version.robotSource().getBytes(StandardCharsets.UTF_8);
        String sourceHash = ScenarioSourcePreparationService.sha256(source);
        if (version.robotSource() == null || version.robotSourceSha256() == null
                || !version.robotSourceSha256().equals(sourceHash)) {
            throw conflict("SCENARIO_SOURCE_INTEGRITY_INVALID");
        }

        var preparationRow = preparation.preparation(projectId, versionId)
                .orElseThrow(() -> conflict("SOURCE_PREPARATION_REQUIRED"));
        var prepared = preparationRow.preparation();
        if (!codec.hash(prepared).equals(preparationRow.integrityHash())
                || !prepared.projectId().equals(projectId) || !prepared.scenarioId().equals(scenarioId)
                || !prepared.versionId().equals(versionId) || !prepared.sourceSha256().equals(sourceHash)
                || prepared.sourceBytes() != source.length
                || !prepared.contentHash().equals(verified.contentHash())
                || !prepared.requestHash().equals(codec.hash(new PreparationCommand(projectId, scenarioId, versionId,
                        prepared.validationId(), prepared.actor(), prepared.contentHash())))
                || !ScenarioSourcePreparationService.GENERATOR_VERSION.equals(prepared.generatorVersion())
                || prepared.certificationHash() == null || !prepared.certificationHash().matches("[0-9a-f]{64}")) {
            throw conflict("SOURCE_PREPARATION_INTEGRITY_INVALID");
        }
        // This audit records the V4 attestation used when source was prepared. The preview can
        // reference an older attestation; require the archived hash to resolve to a persisted
        // project/version certification while verifyPublished() independently checks current V4.
        if (!certifications.containsAttestation(projectId, verified.catalog().configurationVersion(), prepared.certificationHash())) {
            throw conflict("SOURCE_PREPARATION_INTEGRITY_INVALID");
        }
        // The business validation is checked only as an immutable audit link. Current V4 eligibility above
        // is the technical certification and cannot be replaced by this approval.
        var businessValidation = preparation.validation(projectId, versionId, prepared.validationId())
                .orElseThrow(() -> conflict("BUSINESS_VALIDATION_REQUIRED"));
        ScenarioBusinessValidationService.verifyIntegrity(businessValidation, codec);
        if (!businessValidation.validation().scenarioId().equals(scenarioId)
                || !businessValidation.validation().contentHash().equals(prepared.contentHash())) {
            throw conflict("BUSINESS_VALIDATION_STALE");
        }

        var operation = publications.find(projectId, versionId)
                .orElseThrow(() -> conflict("PUBLICATION_OPERATION_NOT_FOUND"));
        var reservation = operation.reservation();
        if (operation.state() != PublicationContracts.State.PUBLISHED || operation.publishedAt() == null
                || !reservation.projectId().equals(projectId) || !reservation.scenarioId().equals(scenarioId)
                || !reservation.versionId().equals(versionId)
                || !reservation.requestHash().equals(codec.hash(new PublicationCommand(1, projectId, scenarioId,
                        versionId, reservation.actor())))
                || !reservation.contentHash().equals(verified.contentHash())
                || !reservation.preparationHash().equals(preparationRow.integrityHash())
                || !reservation.sourceSha256().equals(sourceHash) || reservation.sourceBytes() != source.length
                || !reservation.fileName().equals(version.publishedSuiteReference())
                || version.publishedAt() == null || !version.publishedAt().equals(operation.publishedAt())) {
            throw conflict("PUBLICATION_OPERATION_INTEGRITY_INVALID");
        }
        if (!storage.matchesPublishedContent(reservation.fileName(), version.robotSource())) {
            throw conflict("SCENARIO_PUBLISHED_SOURCE_MISSING");
        }
        var resources = verified.catalog().resources().stream()
                .map(resource -> new VerifiedRobotExecutionSpec.ResourceExpectation(resource.relativePath(), resource.sha256()))
                .toList();
        if (certification.getImageDigest() == null || !certification.getImageDigest().matches("sha256:[0-9a-f]{64}"))
            throw conflict("EXECUTION_IMAGE_CERTIFICATION_INVALID");
        var currentCertification = certifications.findLatest(projectId, verified.catalog().configurationVersion())
                .orElseThrow(() -> conflict("EXECUTION_CERTIFICATION_MISSING"));
        var deadline = currentCertification.expiresAt().minusSeconds(5); // conservative clock-skew margin
        if (!deadline.isAfter(java.time.Instant.now())) throw conflict("EXECUTION_CERTIFICATION_EXPIRED");
        return new Admission(reservation.fileName(), sourceHash, source.length, resources,
                certification.getImageDigest(), deadline);
    }

    public record Admission(String suiteReference, String suiteSha256, long suiteBytes,
                            java.util.List<VerifiedRobotExecutionSpec.ResourceExpectation> resources,
                            String imageDigest, java.time.Instant validUntil) {
        public Admission(String reference, String hash, long size,
                java.util.List<VerifiedRobotExecutionSpec.ResourceExpectation> resources, String image) {
            this(reference, hash, size, resources, image, java.time.Instant.now().plusSeconds(30));
        }
    }

    private record PreparationCommand(UUID projectId, UUID scenarioId, UUID versionId, UUID validationId,
                                      ActorIdentity actor, String contentHash) { }
    private record PublicationCommand(int schemaVersion, UUID projectId, UUID scenarioId, UUID versionId,
                                      ActorIdentity actor) { }

    private static PreviewException conflict(String code) { return new PreviewException(409, code); }
}
