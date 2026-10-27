package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import com.scholarmba.ai.robot.specification.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

final class PreviewFixtures {
    static final ProjectRobotCatalogSnapshot CATALOG = RobotTestFixtures.catalogSnapshot();
    static final UUID PROJECT = CATALOG.projectId();
    static final ActorIdentity ACTOR = new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.SIMULATED);
    static final PreviewCodec CODEC = new PreviewCodec(new ObjectMapper());
    static final String REQUEST = "Ouvrir les eleves et verifier leur affichage";
    static final BusinessTestUnderstanding UNDERSTANDING = new BusinessTestUnderstanding("Ouvrir les eleves", List.of(),
            List.of(new BusinessTestUnderstanding.BusinessStep("Ouvrir les eleves", List.of(), "La page est visible")),
            List.of(), List.of("La page est visible"), List.of(), List.of(), List.of(), List.of());
    static final BusinessUnderstandingValidationResult VALIDATION = new BusinessUnderstandingValidator().validate(UNDERSTANDING, REQUEST);
    static final RobotPlanAssemblyResult ASSEMBLY = new DeterministicRobotPlanAssembler(new RobotCapabilityRegistry(), new RobotPlanValidator())
            .assemble(UNDERSTANDING, VALIDATION, new BusinessToRobotMappingService().map(UNDERSTANDING, CATALOG), CATALOG);
    static PreviewEvidence evidence() {
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        return new PreviewEvidence(1, UUID.randomUUID(), PROJECT, ACTOR, now, now.plusSeconds(600), REQUEST,
                UNDERSTANDING, VALIDATION, ASSEMBLY, CODEC.hash(CATALOG), "a".repeat(64));
    }
    static PreviewEvidence change(PreviewEvidence e, String field, Object value) {
        var json = new ObjectMapper().findAndRegisterModules();
        var node = (com.fasterxml.jackson.databind.node.ObjectNode) json.valueToTree(e);
        node.set(field, json.valueToTree(value));
        return CODEC.decode(node.toString(), PreviewEvidence.class);
    }
    static StoredPreview stored(PreviewEvidence e) {
        return new StoredPreview(e.id(), e.projectId(), e.actor().id(), e.actor().origin().name(), e.expiresAt(),
                CODEC.encode(e), CODEC.hash(e), null, null, null, null);
    }
}
