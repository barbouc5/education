package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.catalog.project.*;
import com.scholarmba.ai.robot.catalog.certification.CertificationRepository;
import com.scholarmba.ai.robot.model.*;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import com.scholarmba.ai.robot.specification.*;
import com.scholarmba.ai.project.security.ActorIdentity;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogPlanAssemblyTest {
    final PreviewCodec codec=new PreviewCodec(new ObjectMapper());
    @Test void arbitraryAuthorizedV4KeywordIsRebuiltWithoutInventingNaturalLanguageCapabilities() {
        var original=RobotTestFixtures.catalogSnapshot();var resource=original.resources().getFirst();
        var id=UUID.randomUUID();
        var keyword=new ProjectRobotKeyword(id,resource.id(),"Verifier le statut eleve","verifierlestatuteleve","Statut métier",0,
                List.of(new ProjectRobotKeywordArgument(UUID.randomUUID(),0,"nom","TEXT",120,true,List.of()),
                        new ProjectRobotKeywordArgument(UUID.randomUUID(),1,"statut","TEXT",120,true,List.of())));
        var catalog=new ProjectRobotCatalogSnapshot(original.projectId(),original.configurationVersion(),original.profile(),original.resources(),List.of(keyword));
        var plan=new RobotPlan("1.0","Statut des élèves",List.of(new RobotStep(keyword.name(),List.of("Dupont","Actif"))));
        var built=CatalogPlanAssembly.assemble(plan,catalog);
        assertThat(built.assembly().plan()).isEqualTo(plan);
        assertThat(built.assembly().traces().getFirst().ruleId()).isEqualTo("HUMAN_V4:"+id);
        assertThat(built.assembly().traces().getFirst().capabilityType()).isNull();
        var certificates=mock(CertificationRepository.class);var now=Instant.now();
        var cert=new CertificationRepository.StoredCertification(catalog.projectId(),catalog.configurationVersion(),"a".repeat(64),"nonce","{}",now,now.plusSeconds(3600),"b".repeat(64));
        when(certificates.findCurrent(catalog.projectId(),catalog.configurationVersion())).thenReturn(Optional.of(cert));
        var evidence=new DeterministicPreviewEvidence(3,UUID.randomUUID(),catalog.projectId(),new ActorIdentity(UUID.randomUUID(),ActorIdentity.Origin.SIMULATED),
                "DETERMINISTIC",now,now.plusSeconds(600),plan.name(),"Vérifier le statut de Dupont",List.of(),catalog.configurationVersion(),codec.hash(catalog),
                cert.manifestHash(),cert.attestationHash(),cert.verifiedAt(),cert.expiresAt(),CatalogPlanAssembly.REGISTRY,CatalogPlanAssembly.RULESET,"fixture",built.mapping(),built.assembly());
        var registry=new RobotCapabilityRegistry();var validator=new RobotPlanValidator();
        var semantic=new DeterministicPreviewSemanticValidator(new DeterministicScenarioMappingService(registry,validator),new DeterministicRobotPlanAssembler(registry,validator),certificates,codec);
        assertThat(semantic.validate(evidence,catalog.projectId(),catalog)).isEqualTo(built);
        when(certificates.findCurrent(catalog.projectId(),catalog.configurationVersion())).thenReturn(Optional.empty());
        assertThatThrownBy(()->semantic.validate(evidence,catalog.projectId(),catalog)).hasMessage("PREVIEW_CERTIFICATION_MISSING");
    }
    @Test void injectionUnknownKeywordsAndWrongArityRemainRejected() {
        var catalog=RobotTestFixtures.catalogSnapshot();
        for(var step:List.of(new RobotStep("Evaluate",List.of("arbitrary")),new RobotStep("Verifier le titre de page",List.of()),
                new RobotStep("Verifier le titre de page",List.of("${INJECTION}")),new RobotStep("Verifier le titre de page",List.of("A    Log    B"))))
            assertThatThrownBy(()->CatalogPlanAssembly.assemble(new RobotPlan("1.0","Scénario",List.of(step)),catalog))
                    .isInstanceOf(com.scholarmba.ai.robot.exception.InvalidRobotPlanException.class);
    }
}
