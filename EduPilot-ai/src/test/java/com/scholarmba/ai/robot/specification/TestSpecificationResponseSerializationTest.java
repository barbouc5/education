package com.scholarmba.ai.robot.specification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
    }
}
