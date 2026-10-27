package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.catalog.project.LogicalCatalogSnapshot;
import com.scholarmba.ai.robot.specification.DeterministicRobotPlanAssembler;
import com.scholarmba.ai.robot.specification.DeterministicScenarioDefinition;
import com.scholarmba.ai.robot.specification.DeterministicScenarioMappingService;
import com.scholarmba.ai.robot.specification.RobotPlanAssemblyStatus;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Creates a persisted deterministic preview only; it has no draft, publisher or runner dependency. */
@Service
public class DeterministicPreviewService {
    private final RobotPlanPreviewService authorization;
    private final PreviewValidationService validation;
    private final DeterministicScenarioMappingService mapper;
    private final DeterministicRobotPlanAssembler assembler;
    private final DeterministicPreviewRepository repository;
    private final DeterministicPreviewCodec proofCodec;
    private final PreviewCodec catalogCodec;
    private final Duration ttl;

    public DeterministicPreviewService(RobotPlanPreviewService authorization, PreviewValidationService validation,
            DeterministicScenarioMappingService mapper, DeterministicRobotPlanAssembler assembler,
            DeterministicPreviewRepository repository,
            DeterministicPreviewCodec proofCodec, PreviewCodec catalogCodec,
            @Value("${edupilot.robot.preview.ttl:PT10M}") Duration ttl) {
        if (ttl.isNegative() || ttl.isZero() || ttl.compareTo(Duration.ofDays(1)) > 0)
            throw new IllegalArgumentException("Preview TTL must be positive and at most one day");
        this.authorization = authorization;
        this.validation = validation;
        this.mapper = mapper;
        this.assembler = assembler;
        this.repository = repository;
        this.proofCodec = proofCodec;
        this.catalogCodec = catalogCodec;
        this.ttl = ttl;
    }

    @Transactional
    public PreviewReceipt create(UUID projectId, DeterministicPreviewRequest request) {
        ActorIdentity actor = authorization.authorize(projectId);
        if (request == null || request.name() == null || request.steps() == null)
            throw new PreviewException(400, "DETERMINISTIC_PREVIEW_REQUEST_REQUIRED");

        String name = request.name().trim();
        String description = request.businessDescription() == null ? null : request.businessDescription().trim();
        if (description != null && description.isEmpty()) description = null;
        List<DeterministicScenarioDefinition.Step> steps = request.steps().stream()
                .map(step -> step == null ? null : new DeterministicScenarioDefinition.Step(
                        step.capability(), step.parameters()))
                .toList();
        var definition = new DeterministicScenarioDefinition(name, steps);

        // Same lock order as the existing preview path: project, active shared resources, then read snapshot.
        validation.lock(projectId);
        ProjectRobotCatalogSnapshot catalog = validation.designCatalog(projectId);
        var mapping = mapper.map(definition, catalog);
        var assembly = assembler.assemble(definition, mapping, catalog);
        if (assembly.status() != RobotPlanAssemblyStatus.ASSEMBLED)
            throw new PreviewException(422, "DETERMINISTIC_PREVIEW_NOT_ASSEMBLED");

        var logical = LogicalCatalogSnapshot.from(catalog);

        Instant createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant expiresAt = createdAt.plus(ttl).truncatedTo(ChronoUnit.MICROS);
        var evidence = new DeterministicPreviewEvidence(2, UUID.randomUUID(), projectId, actor,
                "DETERMINISTIC", createdAt, expiresAt, name, description, steps,
                catalog.configurationVersion(), catalogCodec.hash(logical), null, null, null, null,
                mapping.registryVersion(), mapping.mappingRulesetVersion(), proofCodec.keyId(), mapping, assembly, logical);

        // Re-evaluate logical eligibility immediately before persistence while locks remain held.
        ProjectRobotCatalogSnapshot current = validation.designCatalog(projectId);
        if (current.configurationVersion() != catalog.configurationVersion()
                || !catalogCodec.hash(LogicalCatalogSnapshot.from(current)).equals(evidence.catalogHash()))
            throw new PreviewException(409, "PREVIEW_CATALOG_CHANGED");
        if (!expiresAt.isAfter(Instant.now())) throw new PreviewException(410, "PREVIEW_EXPIRED");

        String payload = proofCodec.encode(evidence);
        String integrityMac = proofCodec.authenticate(evidence);
        repository.insert(evidence, payload, integrityMac);
        return new PreviewReceipt(evidence.id(), evidence.expiresAt(), projectId, "DETERMINISTIC",
                new ValidationResult("VALID", List.of()), assembly, assembly.diagnostics());
    }

    public record PreviewReceipt(UUID previewId, Instant expiresAt, UUID projectId, String generationMode,
            ValidationResult validation, com.scholarmba.ai.robot.specification.RobotPlanAssemblyResult assembly,
            List<com.scholarmba.ai.robot.specification.RobotPlanAssemblyIssue> diagnostics) {
        public PreviewReceipt { diagnostics = List.copyOf(diagnostics); }
    }

    public record ValidationResult(String status, List<String> diagnostics) {
        public ValidationResult { diagnostics = List.copyOf(diagnostics); }
    }
}
