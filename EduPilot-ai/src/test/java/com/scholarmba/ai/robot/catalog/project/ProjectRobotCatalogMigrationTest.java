package com.scholarmba.ai.robot.catalog.project;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class ProjectRobotCatalogMigrationTest {
    private static final String MIGRATION = "db/test-platform/V2__create_project_robot_catalog.sql";

    @Test
    void migrationContainsTheSixProjectCatalogTablesAndDeterministicEduPilotSeed() throws IOException {
        String sql;
        try (var input = getClass().getClassLoader().getResourceAsStream(MIGRATION)) {
            assertThat(input).as("migration V2 présente dans le classpath").isNotNull();
            sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertThat(sql).contains(
                "CREATE TABLE edupilot_test.robot_resource",
                "CREATE TABLE edupilot_test.test_project_robot_resource",
                "CREATE TABLE edupilot_test.test_robot_keyword",
                "CREATE TABLE edupilot_test.test_robot_keyword_argument",
                "CREATE TABLE edupilot_test.test_robot_argument_allowed_value",
                "CREATE TABLE edupilot_test.test_project_robot_profile",
                "00000000-0000-0000-0000-000000000001",
                "00000000-0000-0000-0000-000000002001",
                "00000000-0000-0000-0000-000000003001",
                "00000000-0000-0000-0000-000000004001",
                "'common.robot'",
                "'Ouvrir le navigateur'",
                "'Fermer le navigateur avec diagnostic'"
        );
        assertThat(sql).doesNotContain("UPDATE edupilot_test.test_project", "DELETE FROM");
    }

    @Test
    void migrationPreservesHistoricalRouteOrder() throws IOException {
        String sql;
        try (var input = getClass().getClassLoader().getResourceAsStream(MIGRATION)) {
            assertThat(input).isNotNull();
            sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertThat(sql).containsSubsequence(
                "'/dashboard', 0", "'/eleves', 1", "'/classes', 2", "'/enseignants', 3",
                "'/cours', 4", "'/notes', 5", "'/absences', 6", "'/bulletins', 7",
                "'/ia', 8", "'/administration', 9"
        );
    }
}
