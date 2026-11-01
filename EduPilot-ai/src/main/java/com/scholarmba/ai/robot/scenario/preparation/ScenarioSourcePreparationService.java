package com.scholarmba.ai.robot.scenario.preparation;

import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.robot.catalog.certification.CertificationRepository;
import com.scholarmba.ai.robot.preview.*;
import com.scholarmba.ai.robot.service.RobotFileGenerator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.*;
import static com.scholarmba.ai.robot.scenario.preparation.PreparationContracts.*;

@Service
public class ScenarioSourcePreparationService {
    public static final String GENERATOR_VERSION = "6.3.6-A/1";
    private final DeterministicScenarioVerifier verifier;
    private final ScenarioPreparationRepository repository;
    private final RobotFileGenerator generator;
    private final CertificationRepository certifications;
    private final PreviewCodec codec;
    public ScenarioSourcePreparationService(DeterministicScenarioVerifier verifier, ScenarioPreparationRepository repository,
            RobotFileGenerator generator, CertificationRepository certifications, PreviewCodec codec) {
        this.verifier = verifier; this.repository = repository; this.generator = generator; this.certifications = certifications; this.codec = codec;
    }
    @Transactional
    public SourcePreparation prepare(UUID project, UUID scenario, UUID version, UUID validationId, String expectedHash) {
        var actor = verifier.authorize(project, PREPARE_ROBOT_SOURCE);
        if (validationId == null) throw new PreviewException(400, "BUSINESS_VALIDATION_REQUIRED");
        var draft = verifier.verify(project, scenario, version); verifier.requireHash(draft, expectedHash);
        var approval = repository.validation(project, version, validationId).orElseThrow(() -> new PreviewException(409, "BUSINESS_VALIDATION_REQUIRED"));
        ScenarioBusinessValidationService.verifyIntegrity(approval, codec);
        var validation = approval.validation();
        if (!validation.projectId().equals(project) || !validation.scenarioId().equals(scenario) || !validation.versionId().equals(version)
                || !validation.contentHash().equals(draft.contentHash())) throw new PreviewException(409, "BUSINESS_VALIDATION_STALE");
        String requestHash = codec.hash(new PreparationCommand(project, scenario, version, validationId, actor, expectedHash));
        String source = generator.generate(draft.assembly().plan(), draft.catalog()).robotSource();
        byte[] bytes = source.getBytes(StandardCharsets.UTF_8); String hash = sha256(bytes);
        var existing = repository.preparation(project, version, draft.contentHash());
        if (existing.isPresent()) {
            var row = existing.orElseThrow(); var p = row.preparation();
            if (!codec.hash(p).equals(row.integrityHash())) throw new PreviewException(409, "SOURCE_PREPARATION_INTEGRITY_INVALID");
            if (!requestHash.equals(p.requestHash())) throw new PreviewException(409, "SOURCE_PREPARATION_IDEMPOTENCY_CONFLICT");
            if (!GENERATOR_VERSION.equals(p.generatorVersion()) || !p.contentHash().equals(draft.contentHash())
                    || !p.validationId().equals(validationId) || !p.actor().equals(actor) || !p.projectId().equals(project)
                    || !p.scenarioId().equals(scenario) || !p.versionId().equals(version) || !hash.equals(p.sourceSha256())
                    || p.sourceBytes() != bytes.length || !source.equals(draft.version().robotSource()) || !hash.equals(draft.version().robotSourceSha256()))
                throw new PreviewException(409, "SCENARIO_SOURCE_INTEGRITY_INVALID");
            verifier.recheckCatalog(project);
            return p;
        }
        if (draft.version().robotSource() != null || draft.version().robotSourceSha256() != null)
            throw new PreviewException(409, "SCENARIO_SOURCE_CONFLICT");
        verifier.recheckCatalog(project);
        var certification = certifications.findLatest(project, draft.catalog().configurationVersion())
                .orElseThrow(() -> new PreviewException(409, "CURRENT_CERTIFICATION_REQUIRED"));
        if (certification.attestationHash() == null || !certification.attestationHash().matches("[0-9a-f]{64}"))
            throw new PreviewException(409, "CURRENT_CERTIFICATION_REQUIRED");
        var result = new SourcePreparation(project, scenario, version, validationId, draft.contentHash(), actor, requestHash, hash, bytes.length,
                GENERATOR_VERSION, certification.attestationHash(), Instant.now().truncatedTo(ChronoUnit.MICROS));
        repository.attachSource(project, version, source, hash);
        repository.insertPreparation(result, codec.hash(result));
        return result;
    }
    public static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
    private record PreparationCommand(UUID projectId, UUID scenarioId, UUID versionId, UUID validationId, ActorIdentity actor, String contentHash) { }
}
