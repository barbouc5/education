package com.scholarmba.ai.robot.catalog.project;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class ProjectRobotCatalogLifecycleMigrationTest {
    @Test
    void v3IsAdditivePreservesHistoricalCatalogAndDoesNotInventPhysicalProof() throws Exception {
        String resource = "db/test-platform/V3__add_robot_catalog_lifecycle.sql";
        String sql;
        try (var input = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertThat(input).isNotNull();
            sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertThat(sql).contains("ADD COLUMN validated_configuration_version BIGINT",
                "ADD COLUMN validated_at TIMESTAMPTZ", "ADD COLUMN activated_at TIMESTAMPTZ",
                "ADD COLUMN physical_verified_at TIMESTAMPTZ", "project.technical_key = 'edupilot'");
        assertThat(sql).doesNotContain("ALTER COLUMN sha256 SET NOT NULL", "DELETE FROM",
                "UPDATE edupilot_test.robot_resource");
        assertThat(sql).contains("profile.catalog_configured = TRUE", "profile.resources_configured = TRUE");
    }
}
