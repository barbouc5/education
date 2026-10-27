package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.catalog.certification.CertificationRepository;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.specification.BusinessCapabilityType;
import com.scholarmba.ai.robot.specification.DeterministicRobotMapping;
import com.scholarmba.ai.robot.specification.DeterministicRobotPlanAssembler;
import com.scholarmba.ai.robot.specification.DeterministicScenarioDefinition;
import com.scholarmba.ai.robot.specification.DeterministicScenarioMappingService;
import com.scholarmba.ai.robot.specification.RobotCapabilityRegistry;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DeterministicPreviewSemanticValidatorTest {
    final ProjectRobotCatalogSnapshot catalog = RobotTestFixtures.catalogSnapshot();
    final CertificationRepository certifications = mock(CertificationRepository.class);
    final PreviewCodec codec = new PreviewCodec(new ObjectMapper());
    final RobotCapabilityRegistry registry = new RobotCapabilityRegistry();
    final DeterministicScenarioMappingService mapper = new DeterministicScenarioMappingService(registry,
            new RobotPlanValidator());
    final DeterministicRobotPlanAssembler assembler = new DeterministicRobotPlanAssembler(registry,
            new RobotPlanValidator());
    final DeterministicPreviewSemanticValidator validator = new DeterministicPreviewSemanticValidator(mapper,
            assembler, certifications, codec);
    DeterministicPreviewEvidence evidence;
    CertificationRepository.StoredCertification certification;

    @BeforeEach void setup() {
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        certification = new CertificationRepository.StoredCertification(catalog.projectId(),
                catalog.configurationVersion(), "b".repeat(64), "nonce", "{}", now,
                now.plus(1, ChronoUnit.HOURS), "a".repeat(64));
        when(certifications.findCurrent(catalog.projectId(), catalog.configurationVersion()))
                .thenReturn(Optional.of(certification));
        var step = new DeterministicScenarioDefinition.Step(BusinessCapabilityType.SHELL_VERIFICATION, Map.of());
        var definition = new DeterministicScenarioDefinition("Vérifier le shell", List.of(step));
        var mapping = mapper.map(definition, catalog);
        var assembly = assembler.assemble(definition, mapping, catalog);
        evidence = new DeterministicPreviewEvidence(1, UUID.randomUUID(), catalog.projectId(),
                new com.scholarmba.ai.project.security.ActorIdentity(UUID.randomUUID(),
                        com.scholarmba.ai.project.security.ActorIdentity.Origin.SIMULATED),
                "DETERMINISTIC", now, now.plus(10, ChronoUnit.MINUTES), definition.name(), null,
                definition.steps(), catalog.configurationVersion(), codec.hash(catalog), certification.manifestHash(),
                certification.attestationHash(), certification.verifiedAt(), certification.expiresAt(),
                mapping.registryVersion(), mapping.mappingRulesetVersion(), "key-v1", mapping, assembly);
    }

    @Test void recomputesMappingAndRobotPlanAgainstCurrentCertifiedCatalog() {
        var validated = validator.validate(evidence, catalog.projectId(), catalog);
        assertThat(validated.mapping()).isEqualTo(evidence.mapping());
        assertThat(validated.assembly()).isEqualTo(evidence.assembly());
    }

    @Test void rejectsChangedCatalogAndCertification() {
        var changed = new ProjectRobotCatalogSnapshot(catalog.projectId(), catalog.configurationVersion() + 1,
                catalog.profile(), catalog.resources(), catalog.keywords());
        assertThatThrownBy(() -> validator.validate(evidence, catalog.projectId(), changed))
                .hasMessage("DETERMINISTIC_PREVIEW_VERSION_OR_CATALOG_MISMATCH");

        when(certifications.findCurrent(catalog.projectId(), catalog.configurationVersion())).thenReturn(Optional.of(
                new CertificationRepository.StoredCertification(catalog.projectId(), catalog.configurationVersion(),
                        "c".repeat(64), "nonce", "{}", certification.verifiedAt(), certification.expiresAt(), "d".repeat(64))));
        assertThatThrownBy(() -> validator.validate(evidence, catalog.projectId(), catalog))
                .hasMessage("DETERMINISTIC_PREVIEW_CERTIFICATION_CHANGED");
    }

    @Test void rejectsMappingVersionsAndTracesThatDoNotMatchTheStructuredDefinition() {
        var badMapping = new DeterministicRobotMapping(evidence.mapping().scenarioName(), evidence.mapping().projectId(),
                evidence.mapping().catalogConfigurationVersion(), "obsolete-registry", evidence.mapping().mappingRulesetVersion(),
                evidence.mapping().structuredSteps(), evidence.mapping().resolvedSteps(), evidence.mapping().traces());
        var altered = copy(evidence, badMapping, evidence.assembly(), evidence.registryVersion());
        assertThatThrownBy(() -> validator.validate(altered, catalog.projectId(), catalog))
                .hasMessage("DETERMINISTIC_PREVIEW_MAPPING_INVALID");
    }

    @Test void rejectsAssemblyThatDiffersFromTheValidatedMapping() {
        var changedAssembly = new DeterministicRobotPlanAssembler(new RobotCapabilityRegistry(), new RobotPlanValidator())
                .assemble(new DeterministicScenarioDefinition("Other", evidence.structuredSteps()),
                        mapper.map(new DeterministicScenarioDefinition("Other", evidence.structuredSteps()), catalog), catalog);
        var altered = copy(evidence, evidence.mapping(), changedAssembly, evidence.registryVersion());
        assertThatThrownBy(() -> validator.validate(altered, catalog.projectId(), catalog))
                .hasMessage("DETERMINISTIC_PREVIEW_PLAN_INVALID");
    }

    @Test void schemaTwoDoesNotConsultOrBindToCertification() {
        var logical = com.scholarmba.ai.robot.catalog.project.LogicalCatalogSnapshot.from(catalog);
        var design = new DeterministicPreviewEvidence(2, evidence.id(), evidence.projectId(), evidence.actor(), evidence.generationMode(),
                evidence.createdAt(), evidence.expiresAt(), evidence.scenarioName(), evidence.businessDescription(), evidence.structuredSteps(),
                evidence.catalogConfigurationVersion(), codec.hash(logical), null, null, null, null, evidence.registryVersion(),
                evidence.mappingRulesetVersion(), evidence.integrityKeyId(), evidence.mapping(), evidence.assembly(), logical);
        org.mockito.Mockito.clearInvocations(certifications);
        assertThat(validator.validate(design, catalog.projectId(), catalog).assembly()).isEqualTo(evidence.assembly());
        org.mockito.Mockito.verifyNoInteractions(certifications);
        var different = new ProjectRobotCatalogSnapshot(catalog.projectId(), catalog.configurationVersion(), catalog.profile(), catalog.resources(), List.of(catalog.keywords().getFirst()));
        assertThatThrownBy(() -> validator.validate(design, catalog.projectId(), different)).hasMessage("DETERMINISTIC_PREVIEW_VERSION_OR_CATALOG_MISMATCH");
    }

    DeterministicPreviewEvidence copy(DeterministicPreviewEvidence source, DeterministicRobotMapping mapping,
            com.scholarmba.ai.robot.specification.RobotPlanAssemblyResult assembly, String registryVersion) {
        return new DeterministicPreviewEvidence(source.schemaVersion(), source.id(), source.projectId(), source.actor(),
                source.generationMode(), source.createdAt(), source.expiresAt(), source.scenarioName(),
                source.businessDescription(), source.structuredSteps(), source.catalogConfigurationVersion(),
                source.catalogHash(), source.certificationManifestHash(), source.certificationAttestationHash(),
                source.certificationVerifiedAt(), source.certificationExpiresAt(), registryVersion,
                source.mappingRulesetVersion(), source.integrityKeyId(), mapping, assembly);
    }
}
