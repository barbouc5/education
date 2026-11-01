package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission;
import com.scholarmba.ai.robot.scenario.persistence.RobotScenarioPersistenceRepository;
import com.scholarmba.ai.robot.scenario.preparation.*;
import com.scholarmba.ai.robot.scenario.provenance.ScenarioProvenanceService;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import com.scholarmba.ai.robot.specification.RobotCapabilityRegistry;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;

class StructuredScenarioVersionServiceTest {
    final UUID project=UUID.randomUUID(),scenario=UUID.randomUUID(),version=UUID.randomUUID();
    final DeterministicScenarioVerifier verifier=mock(DeterministicScenarioVerifier.class);
    final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    final DeterministicPreviewService previews=mock(DeterministicPreviewService.class);
    final RobotScenarioPersistenceRepository scenarios=mock(RobotScenarioPersistenceRepository.class);
    final StructuredScenarioVersionService service=new StructuredScenarioVersionService(verifier,mock(ScenarioProvenanceService.class),scenarios,
            mock(ScenarioPreparationRepository.class),mock(DeterministicVersionLineageRepository.class),mock(PreviewValidationService.class),
            previews,mock(DeterministicDraftVersionCreationService.class),mock(RobotPlanPreviewRepository.class),
            mock(DeterministicPreviewProofVerifier.class),mock(DeterministicPreviewSemanticValidator.class),new RobotCapabilityRegistry(),
            new RobotPlanValidator(),new PreviewCodec(new ObjectMapper()),jdbc);
    @Test void deniedUpdateAndDerivationNeverTouchPersistenceOrGenerateProofs() {
        when(verifier.authorize(project,Permission.CREATE_DRAFT)).thenThrow(new PreviewException(403,"PROJECT_PERMISSION_DENIED"));
        for(boolean derive:new boolean[]{false,true})
            assertThatThrownBy(()-> { if(derive)service.derive(project,scenario,version,null); else service.save(project,scenario,version,null); })
                    .isInstanceOfSatisfying(PreviewException.class,e->assertThat(e.status()).isEqualTo(403));
        verifyNoInteractions(jdbc,previews,scenarios); verify(verifier,never()).lock(any(),any(),any());
    }
    @Test void missingConcurrencyTokenCannotStartAWrite() {
        var command=new StructuredScenarioVersionService.Command(null,"request",null);
        assertThatThrownBy(()->service.derive(project,scenario,version,command)).isInstanceOfSatisfying(PreviewException.class,
                e->assertThat(e.code()).isEqualTo("INVALID_STRUCTURED_EDIT_REQUEST"));
        verifyNoInteractions(jdbc,previews,scenarios); verify(verifier,never()).lock(any(),any(),any());
    }
}
