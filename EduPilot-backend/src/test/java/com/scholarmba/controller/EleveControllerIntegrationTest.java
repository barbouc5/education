package com.scholarmba.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EleveControllerIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:15-alpine")
            .withDatabaseName("edupilot_test")
            .withUsername("edupilot_test")
            .withPassword("edupilot_test")
            .withInitScript("db/test/create-scholar-ai-schema.sql");

    @DynamicPropertySource
    static void configurePostgreSql(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void getAllElevesReturnsSeededStudentsWithTheirStatistics() throws Exception {
        ResponseEntity<String> response = restTemplate.getForEntity("/api/eleves", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType()).isNotNull();
        assertThat(response.getHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_JSON)).isTrue();

        JsonNode body = objectMapper.readTree(response.getBody());
        assertThat(body.isArray()).isTrue();
        assertThat(body).hasSize(3);

        Map<String, JsonNode> elevesByNumber = new HashMap<>();
        body.forEach(eleve -> elevesByNumber.put(eleve.path("numeroEleve").asText(), eleve));

        assertThat(elevesByNumber).containsOnlyKeys("ELEV001", "ELEV002", "ELEV003");
        assertEleve(elevesByNumber.get("ELEV001"), "Leclerc", "Alice", 14.75, 1);
        assertEleve(elevesByNumber.get("ELEV002"), "Bernard", "Paul", 9.8, 2);
        assertEleve(elevesByNumber.get("ELEV003"), "Dubois", "Claire", 12.3, 1);
    }

    private static void assertEleve(
            JsonNode eleve,
            String expectedLastName,
            String expectedFirstName,
            double expectedAverage,
            int expectedAbsences) {
        assertThat(eleve).isNotNull();
        assertThat(eleve.path("nom").asText()).isEqualTo(expectedLastName);
        assertThat(eleve.path("prenom").asText()).isEqualTo(expectedFirstName);
        assertThat(eleve.path("moyenne").asDouble()).isEqualTo(expectedAverage);
        assertThat(eleve.path("absences").asInt()).isEqualTo(expectedAbsences);
    }
}
