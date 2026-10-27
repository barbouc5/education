package com.scholarmba.ai.robot.scenario.preparation;

import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.robot.preview.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.*;
import static com.scholarmba.ai.robot.scenario.preparation.PreparationContracts.*;

@Service
public class ScenarioBusinessValidationService {
    private final DeterministicScenarioVerifier verifier;
    private final ScenarioPreparationRepository repository;
    private final PreviewCodec codec;
    public ScenarioBusinessValidationService(DeterministicScenarioVerifier verifier, ScenarioPreparationRepository repository, PreviewCodec codec) {
        this.verifier = verifier; this.repository = repository; this.codec = codec;
    }
    @Transactional
    public Review review(UUID project, UUID scenario, UUID version) {
        verifier.authorize(project, PROJECT_ACCESS);
        var draft = verifier.verifyForBusiness(project, scenario, version);
        return new Review(project, scenario, version, draft.scenario().businessName(), draft.version().businessDescription(),
                draft.assembly().plan(), draft.evidence(), draft.deterministicEvidence(),
                draft.deterministicEvidence() == null ? null : "DETERMINISTIC", draft.contentHash());
    }
    @Transactional
    public BusinessValidation validate(UUID project, UUID scenario, UUID version, String expectedHash, String key) {
        var actor = verifier.authorize(project, VALIDATE_SCENARIO);
        if (key == null || key.isBlank() || !key.equals(key.trim()) || key.length() > 128)
            throw new PreviewException(400, "INVALID_IDEMPOTENCY_KEY");
        var draft = verifier.verifyForBusiness(project, scenario, version);
        verifier.requireHash(draft, expectedHash);
        String requestHash = codec.hash(new ValidationCommand(project, scenario, version, actor, expectedHash));
        var existing = repository.validationByKey(project, actor, key);
        if (existing.isPresent()) {
            var row = existing.orElseThrow(); verifyIntegrity(row, codec);
            if (!requestHash.equals(row.validation().requestHash())) throw new PreviewException(409, "BUSINESS_VALIDATION_IDEMPOTENCY_CONFLICT");
            return row.validation();
        }
        var result = new BusinessValidation(UUID.randomUUID(), project, scenario, version, draft.contentHash(), actor, key,
                requestHash, Instant.now().truncatedTo(ChronoUnit.MICROS));
        verifier.recheckBusinessCatalog(project, draft);
        repository.insertValidation(result, codec.hash(result));
        return result;
    }
    public static void verifyIntegrity(ValidationRow row, PreviewCodec codec) {
        if (!codec.hash(row.validation()).equals(row.integrityHash())) throw new PreviewException(409, "BUSINESS_VALIDATION_INTEGRITY_INVALID");
    }
    private record ValidationCommand(UUID projectId, UUID scenarioId, UUID versionId, ActorIdentity actor, String contentHash) { }
}
