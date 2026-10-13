package com.scholarmba.ai.robot.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RobotKeywordCatalogServiceTest {

    @Test
    void loadsOnlyTheThreeAuthorizedKeywordsAndAngularRoutes() {
        RobotKeywordCatalogService service = new RobotKeywordCatalogService(new ObjectMapper());
        service.initialize();

        assertThat(service.getCatalog().version()).isEqualTo("1.0");
        assertThat(service.getCatalog().keywords())
                .extracting(RobotKeywordDefinition::name)
                .containsExactly(
                        "Aller a la page EduPilot",
                        "Verifier le shell EduPilot",
                        "Verifier le titre de page"
                );

        RobotArgumentDefinition route = service.findByName("Aller a la page EduPilot")
                .orElseThrow()
                .arguments()
                .getFirst();
        assertThat(route.allowedValues()).containsExactly(
                "/dashboard",
                "/eleves",
                "/classes",
                "/enseignants",
                "/cours",
                "/notes",
                "/absences",
                "/bulletins",
                "/ia",
                "/administration"
        );
        assertThat(service.findByName("Evaluate")).isEmpty();
    }
}
