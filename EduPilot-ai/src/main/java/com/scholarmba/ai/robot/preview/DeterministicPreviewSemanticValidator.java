package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.robot.catalog.certification.CertificationRepository;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.catalog.project.LogicalCatalogSnapshot;
import com.scholarmba.ai.robot.specification.DeterministicRobotPlanAssembler;
import com.scholarmba.ai.robot.specification.DeterministicScenarioDefinition;
import com.scholarmba.ai.robot.specification.DeterministicScenarioMappingService;
import com.scholarmba.ai.robot.specification.RobotCapabilityRegistry;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Rebuilds the deterministic mapping and plan against the currently eligible project catalog. */
@Service
public class DeterministicPreviewSemanticValidator {
    private final DeterministicScenarioMappingService mapper;
    private final DeterministicRobotPlanAssembler assembler;
    private final CertificationRepository certifications;
    private final PreviewCodec catalogCodec;

    public DeterministicPreviewSemanticValidator(DeterministicScenarioMappingService mapper,
            DeterministicRobotPlanAssembler assembler, CertificationRepository certifications, PreviewCodec catalogCodec) {
        this.mapper = mapper;
        this.assembler = assembler;
        this.certifications = certifications;
        this.catalogCodec = catalogCodec;
    }

    public ValidatedPlan validate(DeterministicPreviewEvidence evidence,
            UUID projectId, ProjectRobotCatalogSnapshot catalog) {
        if (evidence == null || catalog == null || projectId == null
                || (evidence.schemaVersion() != 1 && evidence.schemaVersion() != 2 && evidence.schemaVersion() != 3) || !"DETERMINISTIC".equals(evidence.generationMode())
                || !projectId.equals(evidence.projectId()) || !projectId.equals(catalog.projectId())
                || evidence.scenarioName() == null || evidence.structuredSteps() == null
                || evidence.createdAt() == null || evidence.expiresAt() == null
                || !evidence.expiresAt().isAfter(evidence.createdAt())
                || !(evidence.schemaVersion() == 3 ? CatalogPlanAssembly.REGISTRY : RobotCapabilityRegistry.REGISTRY_VERSION).equals(evidence.registryVersion())
                || !(evidence.schemaVersion() == 3 ? CatalogPlanAssembly.RULESET : DeterministicScenarioMappingService.RULESET_VERSION).equals(evidence.mappingRulesetVersion())
                || evidence.catalogConfigurationVersion() != catalog.configurationVersion()
                || !catalogCodec.hash(evidence.schemaVersion() == 2 ? LogicalCatalogSnapshot.from(catalog) : catalog).equals(evidence.catalogHash()))
            throw new PreviewException(409, "DETERMINISTIC_PREVIEW_VERSION_OR_CATALOG_MISMATCH");

        if (evidence.schemaVersion() == 2) {
            if (evidence.logicalCatalog() == null
                    || !evidence.logicalCatalog().equals(LogicalCatalogSnapshot.from(catalog))
                    || !catalogCodec.hash(evidence.logicalCatalog()).equals(evidence.catalogHash())
                    || evidence.certificationAttestationHash() != null || evidence.certificationManifestHash() != null
                    || evidence.certificationVerifiedAt() != null || evidence.certificationExpiresAt() != null)
                throw new PreviewException(409, "DETERMINISTIC_DESIGN_SNAPSHOT_INVALID");
            catalog = evidence.logicalCatalog().forMapping();
        } else {
            // Historical proofs retain their original certification contract. No silent upgrade.
            var certification = certifications.findCurrent(projectId, catalog.configurationVersion())
                    .orElseThrow(() -> new PreviewException(409, "PREVIEW_CERTIFICATION_MISSING"));
            if (evidence.certificationAttestationHash() == null || evidence.certificationManifestHash() == null
                    || evidence.certificationVerifiedAt() == null || evidence.certificationExpiresAt() == null
                    || !evidence.certificationAttestationHash().equals(certification.attestationHash())
                    || !evidence.certificationManifestHash().equals(certification.manifestHash())
                    || !evidence.certificationExpiresAt().equals(certification.expiresAt())
                    || !evidence.certificationVerifiedAt().equals(certification.verifiedAt()))
                throw new PreviewException(409, "DETERMINISTIC_PREVIEW_CERTIFICATION_CHANGED");

        }

        if (evidence.schemaVersion() == 3) {
            if (evidence.logicalCatalog() != null || !evidence.structuredSteps().isEmpty() || evidence.assembly() == null
                    || evidence.assembly().plan() == null || !evidence.scenarioName().equals(evidence.assembly().plan().name()))
                throw new PreviewException(409, "HUMAN_CATALOG_PROOF_INVALID");
            var rebuilt = CatalogPlanAssembly.assemble(evidence.assembly().plan(), catalog);
            if (!rebuilt.mapping().equals(evidence.mapping()) || !rebuilt.assembly().equals(evidence.assembly()))
                throw new PreviewException(409, "HUMAN_CATALOG_PROOF_INVALID");
            return rebuilt;
        }
        var definition = new DeterministicScenarioDefinition(evidence.scenarioName(), evidence.structuredSteps());
        var mapping = mapper.map(definition, catalog);
        if (!mapping.equals(evidence.mapping()))
            throw new PreviewException(409, "DETERMINISTIC_PREVIEW_MAPPING_INVALID");
        var assembly = assembler.assemble(definition, mapping, catalog);
        if (!assembly.equals(evidence.assembly()))
            throw new PreviewException(409, "DETERMINISTIC_PREVIEW_PLAN_INVALID");
        return new ValidatedPlan(mapping, assembly);
    }

    public record ValidatedPlan(com.scholarmba.ai.robot.specification.DeterministicRobotMapping mapping,
            com.scholarmba.ai.robot.specification.RobotPlanAssemblyResult assembly) { }
}
