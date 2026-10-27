package com.scholarmba.ai.robot.specification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.model.RobotStep;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TestSpecificationResponseSerializationTest {
    @Test
    void serializesSemanticAndMappingContractFields() throws Exception {
        TestSpecificationResponse response = new TestSpecificationResponse(
                UUID.fromString("00000000-0000-0000-0000-000000000001"), 3L,
                new BusinessTestSpecification("Consulter les élèves", List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of()),
                List.of(), List.of(), false, "INCOMPLETE", "BLOCKED", List.of("Quel élève faut-il consulter ?"));

        JsonNode json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(response));

        assertThat(json.path("understandingStatus").asText()).isEqualTo("INCOMPLETE");
        assertThat(json.path("mappingStatus").asText()).isEqualTo("BLOCKED");
        assertThat(json.path("clarificationQuestions").size()).isEqualTo(1);
        assertThat(json.path("mappingRuleIds").size()).isZero();
        assertThat(json.path("mappingDiagnosticStatus").asText()).isEqualTo("BLOCKED");
        assertThat(json.path("mappingDiagnostics").isArray()).isTrue();
        assertThat(json.path("mappingDiagnostics").size()).isZero();
        assertThat(json.has("robotPlanAssembly")).isFalse();
    }

    @Test
    void serializesPrecisePerStepMappingDiagnosticAdditively() throws Exception {
        RobotStepMappingDiagnostic diagnostic = new RobotStepMappingDiagnostic(0,
                RobotStepMappingDiagnostic.Status.MAPPED,
                new BusinessCapabilityRequest(0, BusinessCapabilityType.NAVIGATION, "page", List.of("/eleves")),
                "Aller a la page EduPilot", "SEMANTIC_NAVIGATION_V2", "Capacité résolue");
        TestSpecificationResponse response = new TestSpecificationResponse(
                UUID.fromString("00000000-0000-0000-0000-000000000001"), 3L,
                new BusinessTestSpecification("Consulter les élèves", List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of()),
                List.of(), List.of(), true, "COMPLETE", "MAPPED", List.of(),
                List.of("SEMANTIC_NAVIGATION_V2"), false, 0, List.of(), 0L,
                "MAPPED", List.of(diagnostic));

        JsonNode json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(response));

        assertThat(json.path("mappingDiagnosticStatus").asText()).isEqualTo("MAPPED");
        assertThat(json.path("mappingDiagnostics").get(0).path("status").asText()).isEqualTo("MAPPED");
        assertThat(json.path("mappingDiagnostics").get(0).path("capability").path("type").asText())
                .isEqualTo("NAVIGATION");
        assertThat(json.path("mappingDiagnostics").get(0).path("capability").path("arguments").get(0).asText())
                .isEqualTo("/eleves");
    }

    @Test
    void serializesAssembledPlanAdditivelyWithoutChangingRobotPlanJson() throws Exception {
        UUID projectId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        RobotPlan plan = new RobotPlan("1.0", "Consulter les élèves", List.of(
                new RobotStep("Aller a la page EduPilot", List.of("/eleves"))));
        RobotPlanAssemblyResult assembly = new RobotPlanAssemblyResult(RobotPlanAssemblyStatus.ASSEMBLED,
                plan, projectId, 3L, RobotCapabilityRegistry.REGISTRY_VERSION,
                BusinessToRobotMappingService.RULESET_VERSION,
                List.of(new RobotPlanStepTrace(0, 0, BusinessCapabilityType.NAVIGATION,
                        "Aller a la page EduPilot", "SEMANTIC_NAVIGATION_V2", List.of())), List.of());
        TestSpecificationResponse response = new TestSpecificationResponse(projectId, 3L,
                new BusinessTestSpecification("Consulter les élèves", List.of(), List.of(), List.of(),
                        List.of(), List.of(), List.of(), List.of()),
                List.of(), List.of(), true, "COMPLETE", "MAPPED", List.of(),
                List.of("SEMANTIC_NAVIGATION_V2"), false, 0, List.of(), 0L,
                "MAPPED", List.of(), assembly);

        JsonNode json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(response));

        assertThat(json.path("robotPlanAssembly").path("status").asText()).isEqualTo("ASSEMBLED");
        assertThat(json.path("robotPlanAssembly").path("plan").path("schemaVersion").asText()).isEqualTo("1.0");
        assertThat(json.path("robotPlanAssembly").path("plan").path("steps").get(0).path("keyword").asText())
                .isEqualTo("Aller a la page EduPilot");
        assertThat(json.path("robotPlanAssembly").path("traces").get(0).path("businessStepIndex").asInt())
                .isZero();
    }

    @Test
    void serializesRefusalWithExplicitNullPlanAndNoPartialTrace() throws Exception {
        RobotPlanAssemblyResult refusal = RobotPlanAssemblyResult.refused(null, 0L,
                RobotCapabilityRegistry.REGISTRY_VERSION, BusinessToRobotMappingService.RULESET_VERSION,
                List.of(new RobotPlanAssemblyIssue("MAPPING_NOT_COMPLETE", null, "Mapping incomplet")));

        JsonNode json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(refusal));

        assertThat(json.path("status").asText()).isEqualTo("NOT_ASSEMBLED");
        assertThat(json.has("plan")).isTrue();
        assertThat(json.get("plan").isNull()).isTrue();
        assertThat(json.path("traces").isEmpty()).isTrue();
    }
}
