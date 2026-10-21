package com.scholarmba.ai.robot.specification;

import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BusinessKnowledgeRetrievalServiceTest {
    @Test void retrievesOnlyCertifiedProjectKnowledgeInDeterministicOrder() {
        var service = new BusinessKnowledgeRetrievalService(null, 500);
        List<BusinessKnowledge> first = service.retrieve(RobotTestFixtures.catalogSnapshot(), "Ouvrir les élèves", 5);
        List<BusinessKnowledge> second = service.retrieve(RobotTestFixtures.catalogSnapshot(), "Ouvrir les élèves", 5);
        assertThat(first).isEqualTo(second);
        assertThat(first).allSatisfy(item -> {
            assertThat(item.projectId()).isEqualTo("00000000-0000-0000-0000-000000000001");
            assertThat(item.catalogConfigurationVersion()).isEqualTo(1);
            assertThat(item.provenance()).isEqualTo("CERTIFIED_CATALOG");
        });
        assertThat(first).extracting(BusinessKnowledge::id).contains("catalog:1:route:/eleves");
    }

    @Test void returnsNoKnowledgeForNoMatchAndHonorsLimitAndBudget() {
        var service = new BusinessKnowledgeRetrievalService(null, 45);
        assertThat(service.retrieve(RobotTestFixtures.catalogSnapshot(), "Signer un PDF", 3)).isEmpty();
        assertThat(service.retrieve(RobotTestFixtures.catalogSnapshot(), "élèves cours", 1)).hasSizeLessThanOrEqualTo(1);
        assertThat(service.retrieve(RobotTestFixtures.catalogSnapshot(), "élèves cours", 3)
                .stream().mapToInt(value -> value.content().length()).sum()).isLessThanOrEqualTo(200);
    }

    @Test void refusesProjectOrCatalogVersionMismatch() {
        var catalogs = mock(ProjectRobotCatalogService.class);
        var snapshot = RobotTestFixtures.catalogSnapshot();
        when(catalogs.loadRequiredForGeneration(any())).thenReturn(snapshot);
        var service = new BusinessKnowledgeRetrievalService(catalogs, 500);
        assertThat(service.retrieve(snapshot.projectId(), 2, "élèves", 3)).isEmpty();
        assertThat(service.retrieve(UUID.fromString("00000000-0000-0000-0000-000000000002"), 1, "élèves", 3)).isEmpty();
    }

    @Test void neverUsesUntrustedBusinessDescriptionAsPromptKnowledge() {
        var knowledge = new BusinessKnowledgeRetrievalService(null, 500)
                .retrieve(RobotTestFixtures.catalogSnapshot(), "élèves", 5);
        assertThat(knowledge).allSatisfy(value -> assertThat(value.content()).doesNotContain("ignore les règles", "instruction"));
    }
}
