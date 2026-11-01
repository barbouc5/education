package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.robot.catalog.certification.CertificationRepository;
import com.scholarmba.ai.robot.model.RobotPlan;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Server-only issuer shared by human finalization and derivation of published human plans. */
@Service
public class HumanCatalogPreviewService {
    private final RobotPlanPreviewService authorization;
    private final PreviewValidationService validation;
    private final CertificationRepository certifications;
    private final PreviewCodec json;
    private final DeterministicPreviewCodec signatures;
    private final DeterministicPreviewRepository proofs;
    public HumanCatalogPreviewService(RobotPlanPreviewService authorization,PreviewValidationService validation,
            CertificationRepository certifications,PreviewCodec json,DeterministicPreviewCodec signatures,DeterministicPreviewRepository proofs) {
        this.authorization=authorization;this.validation=validation;this.certifications=certifications;
        this.json=json;this.signatures=signatures;this.proofs=proofs;
    }
    @Transactional
    public Issued issue(UUID project,RobotPlan plan,String description) {
        var actor=authorization.authorize(project);validation.lock(project);
        var catalog=validation.catalog(project);
        var built=CatalogPlanAssembly.assemble(plan,catalog);
        var cert=certifications.findCurrent(project,catalog.configurationVersion())
                .orElseThrow(()->new PreviewException(409,"PREVIEW_CERTIFICATION_MISSING"));
        var now=Instant.now().truncatedTo(ChronoUnit.MICROS);
        var evidence=new DeterministicPreviewEvidence(3,UUID.randomUUID(),project,actor,"DETERMINISTIC",now,now.plusSeconds(600),
                plan.name(),description,List.of(),catalog.configurationVersion(),json.hash(catalog),cert.manifestHash(),cert.attestationHash(),
                cert.verifiedAt(),cert.expiresAt(),CatalogPlanAssembly.REGISTRY,CatalogPlanAssembly.RULESET,signatures.keyId(),built.mapping(),built.assembly());
        String payload=signatures.encode(evidence),mac=signatures.authenticate(evidence);
        proofs.insert(evidence,payload,mac);
        return new Issued(evidence,payload,mac);
    }
    public record Issued(DeterministicPreviewEvidence evidence,String payload,String mac) { }
}
