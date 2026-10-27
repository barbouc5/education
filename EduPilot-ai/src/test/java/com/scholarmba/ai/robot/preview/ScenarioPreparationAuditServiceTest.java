package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.scenario.audit.*;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.scenario.preparation.*;
import com.scholarmba.ai.robot.scenario.provenance.ScenarioProvenanceService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.time.Instant;
import java.util.*;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.*;
import static com.scholarmba.ai.robot.scenario.preparation.PreparationContracts.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ScenarioPreparationAuditServiceTest {
    final UUID scenario = UUID.randomUUID(), version = UUID.randomUUID();
    final ScenarioProvenanceService provenance = mock(ScenarioProvenanceService.class);
    final ScenarioPreparationRepository audits = mock(ScenarioPreparationRepository.class);
    final RobotScenarioPersistenceRepository scenarios = mock(RobotScenarioPersistenceRepository.class);
    final ScenarioPreparationAuditService service = new ScenarioPreparationAuditService(provenance, audits, scenarios, CODEC);
    final String content = "a".repeat(64), source = "*** Test Cases ***\nÉcole\n    No Operation\n";
    BusinessValidation validation;
    SourcePreparation preparation;
    @SuppressWarnings("unchecked")
    static <T> T changeAudit(T value, String field, Object replacement) {
        try {
            var mapper = new ObjectMapper().findAndRegisterModules();
            var json = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(CODEC.encode(value));
            json.set(field, mapper.readTree(CODEC.encode(replacement)));
            return (T) CODEC.decode(json.toString(), value.getClass());
        } catch (java.io.IOException exception) { throw new AssertionError(exception); }
    }
    @BeforeEach void setup() {
        when(provenance.read(PROJECT, scenario, version)).thenReturn(new ScenarioProvenanceService.Receipt(PROJECT, scenario, version, ScenarioProvenanceService.Kind.DETERMINISTIC, ASSEMBLY));
        validation = validation(UUID.randomUUID(), "first", Instant.EPOCH);
        preparation = new SourcePreparation(PROJECT, scenario, version, validation.id(), content, ACTOR,
                CODEC.hash(Map.of("projectId",PROJECT,"scenarioId",scenario,"versionId",version,"validationId",validation.id(),"actor",ACTOR,"contentHash",content)),
                ScenarioSourcePreparationService.sha256(source.getBytes(java.nio.charset.StandardCharsets.UTF_8)), source.getBytes(java.nio.charset.StandardCharsets.UTF_8).length,
                "archive-generator", "b".repeat(64), Instant.EPOCH.plusSeconds(1));
        when(audits.validations(PROJECT,version)).thenReturn(List.of()); when(audits.preparation(PROJECT,version)).thenReturn(Optional.empty());
        when(scenarios.findVersionById(PROJECT,version)).thenReturn(Optional.of(new StoredRobotScenarioVersion(version,scenario,PROJECT,1,"Archive","{}",source,
                preparation.sourceSha256(),1,RobotScenarioVersionPublicationStatus.DRAFT,null,null,Instant.EPOCH)));
    }
    BusinessValidation validation(UUID id, String key, Instant at) {
        return new BusinessValidation(id,PROJECT,scenario,version,content,ACTOR,key,
                CODEC.hash(Map.of("projectId",PROJECT,"scenarioId",scenario,"versionId",version,"actor",ACTOR,"contentHash",content)),at);
    }
    void prepared() {
        when(audits.validations(PROJECT,version)).thenReturn(List.of(new ValidationRow(validation,CODEC.hash(validation))));
        when(audits.preparation(PROJECT,version)).thenReturn(Optional.of(new PreparationRow(preparation,CODEC.hash(preparation))));
    }
    ScenarioPreparationAuditService.Receipt read() { return service.read(PROJECT,scenario,version); }
    @Test void noAuditIsExplicitNullAndNeverInferredFromSource() throws Exception {
        var receipt = read(); assertThat(receipt.businessValidations()).isEmpty(); assertThat(receipt.sourcePreparation()).isNull();
        var json = new ObjectMapper().readTree(CODEC.encode(receipt)); assertThat(json.size()).isEqualTo(5); assertThat(json.get("sourcePreparation").isNull()).isTrue();
        verifyNoInteractions(scenarios);
    }
    @Test void validationsAreSortedByTimeThenUnsignedCanonicalId() {
        var first=validation(UUID.fromString("80000000-0000-0000-0000-000000000000"),"a",Instant.EPOCH);
        var second=validation(UUID.fromString("00000000-0000-0000-0000-000000000001"),"b",Instant.EPOCH);
        var third=validation(UUID.randomUUID(),"c",Instant.EPOCH.plusSeconds(1));
        when(audits.validations(PROJECT,version)).thenReturn(List.of(new ValidationRow(third,CODEC.hash(third)),new ValidationRow(first,CODEC.hash(first)),new ValidationRow(second,CODEC.hash(second))));
        assertThat(read().businessValidations()).containsExactly(second,first,third);
    }
    @Test void preparedAuditUsesItsOwnValidationAndNeverCurrentV4OrGenerator() { prepared(); assertThat(read().sourcePreparation()).isEqualTo(preparation); }
    @ParameterizedTest @ValueSource(strings={"validationHash","validationScope","validationCommand","duplicate","preparationHash","preparationScope","preparationCommand","missingValidation","linkedContent","sourceHash","sourceBytes","sourceAbsent"})
    void corruptedAuditsNeverBecomeEmpty(String anomaly) {
        prepared();
        if(anomaly.equals("validationScope")) validation=changeAudit(validation,"scenarioId",UUID.randomUUID());
        if(anomaly.equals("validationCommand")) validation=changeAudit(validation,"requestHash","0".repeat(64));
        if(anomaly.equals("preparationScope")) preparation=changeAudit(preparation,"scenarioId",UUID.randomUUID());
        if(anomaly.equals("preparationCommand")) preparation=changeAudit(preparation,"requestHash","0".repeat(64));
        if(anomaly.equals("linkedContent")) { validation=changeAudit(validation,"contentHash","0".repeat(64)); validation=changeAudit(validation,"requestHash",CODEC.hash(Map.of("projectId",PROJECT,"scenarioId",scenario,"versionId",version,"actor",ACTOR,"contentHash",validation.contentHash()))); }
        if(anomaly.equals("sourceHash")) preparation=changeAudit(preparation,"sourceSha256","0".repeat(64));
        if(anomaly.equals("sourceBytes")) preparation=changeAudit(preparation,"sourceBytes",1L);
        var vr = new ValidationRow(validation,anomaly.equals("validationHash")?"0".repeat(64):CODEC.hash(validation));
        when(audits.validations(PROJECT,version)).thenReturn(anomaly.equals("missingValidation")?List.of():anomaly.equals("duplicate")?List.of(vr,vr):List.of(vr));
        when(audits.preparation(PROJECT,version)).thenReturn(Optional.of(new PreparationRow(preparation,anomaly.equals("preparationHash")?"0".repeat(64):CODEC.hash(preparation))));
        if(anomaly.equals("sourceAbsent")) when(scenarios.findVersionById(PROJECT,version)).thenReturn(Optional.empty());
        assertThatThrownBy(this::read).isInstanceOfSatisfying(PreviewException.class,e->assertThat(e.status()).isEqualTo(409));
    }
    @ParameterizedTest @ValueSource(strings={"PROJECT_PERMISSION_DENIED","SCENARIO_NOT_FOUND","SCENARIO_VERSION_NOT_FOUND","SCENARIO_PROVENANCE_INTEGRITY_INVALID"})
    void originChecksAreNotBypassed(String code) {
        when(provenance.read(PROJECT,scenario,version)).thenThrow(new PreviewException(code.contains("NOT_FOUND")?404:409,code));
        assertThatThrownBy(this::read).hasMessage(code); verifyNoInteractions(audits,scenarios);
    }
    @Test void historicalOriginIsRefusedEvenWithSource() {
        when(provenance.read(PROJECT,scenario,version)).thenReturn(new ScenarioProvenanceService.Receipt(PROJECT,scenario,version,ScenarioProvenanceService.Kind.HISTORICAL,null));
        assertThatThrownBy(this::read).hasMessage("DETERMINISTIC_PROVENANCE_REQUIRED"); verifyNoInteractions(audits,scenarios);
    }
    @Test void databaseFailureDoesNotBecomeAbsence() {
        when(audits.validations(PROJECT,version)).thenThrow(new DataAccessResourceFailureException("offline"));
        assertThatThrownBy(this::read).isInstanceOf(DataAccessResourceFailureException.class);
    }
    @Test void restReadOnlyContractAndIdentityHeaderRejection() throws Exception {
        var mvc=MockMvcBuilders.standaloneSetup(new ScenarioPreparationAuditController(service)).setControllerAdvice(new ScenarioPreparationAuditExceptionHandler()).build();
        String url="/api/test-projects/"+PROJECT+"/scenarios/"+scenario+"/versions/"+version+"/preparation-audits";
        mvc.perform(get(url)).andExpect(status().isOk()).andExpect(jsonPath("$.businessValidations").isEmpty());
        mvc.perform(get(url).header("X-Actor-Id",ACTOR.id())).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CLIENT_IDENTITY_FORBIDDEN"));
        verify(audits).validations(PROJECT,version); verify(audits).preparation(PROJECT,version); verifyNoMoreInteractions(audits);
    }
}
