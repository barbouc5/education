package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.scenario.preparation.ScenarioPreparationRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DeterministicDraftVersionCreationServiceTest {
    final UUID project = UUID.randomUUID(), scenario = UUID.randomUUID(), base = UUID.randomUUID(), preview = UUID.randomUUID();
    final RobotPlanPreviewService authorization = mock(RobotPlanPreviewService.class);
    final PreviewValidationService validation = mock(PreviewValidationService.class);
    final ScenarioPreparationRepository locks = mock(ScenarioPreparationRepository.class);
    final RobotPlanPreviewRepository previews = mock(RobotPlanPreviewRepository.class);
    final DeterministicPreviewRepository writer = mock(DeterministicPreviewRepository.class);
    final RobotScenarioPersistenceRepository scenarios = mock(RobotScenarioPersistenceRepository.class);
    final DeterministicVersionLineageRepository lineage = mock(DeterministicVersionLineageRepository.class);
    final DeterministicDraftVersionCreationService service = new DeterministicDraftVersionCreationService(
            authorization, validation, locks, previews, writer, scenarios, lineage,
            mock(DeterministicPreviewProofVerifier.class), mock(DeterministicPreviewSemanticValidator.class), new PreviewCodec(new ObjectMapper()));
    final DeterministicVersionDraftRequest request = new DeterministicVersionDraftRequest(preview, base, "V2");

    @Test void unauthorizedRequestNeverLocksOrWrites() {
        when(authorization.authorize(project)).thenThrow(new PreviewException(403, "PROJECT_PERMISSION_DENIED"));
        assertThatThrownBy(() -> service.create(project, scenario, request)).isInstanceOf(PreviewException.class);
        verifyNoInteractions(validation, locks, previews, writer, scenarios, lineage);
    }
    @Test void existingLifecycleLockPrefixPrecedesPreviewLockEvenForHistoricalCatalogBase() {
        var now = Instant.now();
        when(authorization.authorize(project)).thenReturn(new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.SIMULATED));
        when(scenarios.findScenario(project, scenario)).thenReturn(Optional.of(new StoredRobotScenario(scenario, project,
                "Existing", RobotScenarioStatus.ACTIVE, null, now, now)));
        when(scenarios.findVersionById(project, base)).thenReturn(Optional.of(new StoredRobotScenarioVersion(base, scenario,
                project, 1, "V1", "{}", "source", "a".repeat(64), 4,
                RobotScenarioVersionPublicationStatus.PUBLISHED, "historical.robot", now, now)));
        when(previews.lock(project, preview)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.create(project, scenario, request)).isInstanceOfSatisfying(PreviewException.class,
                e -> assertThat(e.code()).isEqualTo("PREVIEW_NOT_FOUND"));
        var order = inOrder(validation, locks, previews);
        order.verify(validation).lock(project);
        order.verify(locks).lockScenarioAndVersion(project, scenario, base);
        order.verify(previews).lock(project, preview);
        verifyNoInteractions(writer, lineage);
        verify(scenarios, never()).createNextVersion(any(), any(), any(), any(), any(), any(), any(), anyLong());
    }
    @Test void invalidMetadataStopsBeforeAnyLock() {
        assertThatThrownBy(() -> service.create(project, scenario,
                new DeterministicVersionDraftRequest(preview, base, " "))).isInstanceOf(PreviewException.class);
        verifyNoInteractions(validation, locks, previews, writer, scenarios, lineage);
    }
}
