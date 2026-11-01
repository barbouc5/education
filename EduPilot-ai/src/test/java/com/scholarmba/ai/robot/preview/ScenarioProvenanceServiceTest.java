package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.project.model.TestProject;
import com.scholarmba.ai.project.repository.TestProjectRepository;
import com.scholarmba.ai.project.security.*;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.scenario.preparation.*;
import com.scholarmba.ai.robot.scenario.provenance.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.time.Instant;
import java.util.*;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ScenarioProvenanceServiceTest {
    final UUID scenario = UUID.randomUUID(), version = UUID.randomUUID();
    final TestProjectRepository projects = mock(TestProjectRepository.class);
    final RobotScenarioPersistenceRepository scenarios = mock(RobotScenarioPersistenceRepository.class);
    final ScenarioPreparationRepository preparation = mock(ScenarioPreparationRepository.class);
    final ProjectAuthorizationService permissions = mock(ProjectAuthorizationService.class);
    final ScenarioProvenanceService service = new ScenarioProvenanceService(() -> ACTOR, permissions, projects, scenarios, preparation, CODEC);
    PreviewEvidence evidence;

    @BeforeEach void fixture() {
        evidence = evidence();
        when(projects.findById(PROJECT)).thenReturn(Optional.of(mock(TestProject.class)));
        when(scenarios.findScenario(PROJECT, scenario)).thenReturn(Optional.of(new StoredRobotScenario(scenario, PROJECT, "Nom", RobotScenarioStatus.ACTIVE, null, Instant.now(), Instant.now())));
        version(RobotScenarioVersionPublicationStatus.DRAFT, CODEC.encode(ASSEMBLY.plan()), CATALOG.configurationVersion());
        when(scenarios.hasDeterministicProvenance(PROJECT, version)).thenReturn(true);
        provenance(evidence, CODEC.encode(evidence), CODEC.hash(evidence), CODEC.hash(evidence), evidence.id(), evidence.actor(), PROJECT, version, scenario, version, Instant.now());
    }
    void version(RobotScenarioVersionPublicationStatus status, String plan, long catalog) {
        when(scenarios.findVersionById(PROJECT, version)).thenReturn(Optional.of(new StoredRobotScenarioVersion(version, scenario, PROJECT, 1,
                "Description", plan, "historical-or-deterministic-source", "a".repeat(64), catalog, status, null, null, Instant.now())));
    }
    void provenance(PreviewEvidence e, String payload, String hash, String previewHash, UUID previewId, ActorIdentity actor,
                    UUID project, UUID id, UUID consumedScenario, UUID consumedVersion, Instant consumed) {
        when(preparation.provenance(PROJECT, version)).thenReturn(Optional.of(new PreparationContracts.Provenance(id, project, previewId, actor,
                payload, hash, consumedScenario, consumedVersion, consumed, previewHash)));
    }
    ScenarioProvenanceService.Receipt read() { return service.read(PROJECT, scenario, version); }

    @Test void historicalClassificationUsesOnlyThePersistedMarkerAndKeepsNullInJson() throws Exception {
        when(scenarios.hasDeterministicProvenance(PROJECT, version)).thenReturn(false);
        var mvc = MockMvcBuilders.standaloneSetup(new ScenarioProvenanceController(service)).setControllerAdvice(new ScenarioProvenanceExceptionHandler()).build();
        var body = mvc.perform(get(url())).andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("HISTORICAL"))
                .andReturn().getResponse().getContentAsString();
        var tree = new ObjectMapper().readTree(body);
        assertThat(tree.size()).isEqualTo(5); assertThat(tree.has("robotPlanAssembly")).isTrue(); assertThat(tree.path("robotPlanAssembly").isNull()).isTrue();
        verifyNoInteractions(preparation);
        verify(permissions).require(ACTOR, PROJECT, ProjectAuthorizationService.Permission.PROJECT_ACCESS);
    }
    @ParameterizedTest @ValueSource(strings = {"DRAFT", "PUBLISHED", "ARCHIVED", "EXPIRED"})
    void archiveReadingNeverDependsOnCurrentCertificationOrPreviewTtl(String state) {
        if (state.equals("PUBLISHED")) version(RobotScenarioVersionPublicationStatus.PUBLISHED, CODEC.encode(ASSEMBLY.plan()), CATALOG.configurationVersion());
        if (state.equals("ARCHIVED")) when(scenarios.findScenario(PROJECT, scenario)).thenReturn(Optional.of(new StoredRobotScenario(scenario, PROJECT,
                "Nom", RobotScenarioStatus.ARCHIVED, null, Instant.now(), Instant.now())));
        if (state.equals("EXPIRED")) {
            evidence = change(change(evidence, "createdAt", Instant.now().minusSeconds(2000)), "expiresAt", Instant.now().minusSeconds(1000));
            provenance(evidence, CODEC.encode(evidence), CODEC.hash(evidence), CODEC.hash(evidence), evidence.id(), evidence.actor(), PROJECT, version, scenario, version, Instant.now());
        }
        var result = read();
        assertThat(result.kind()).isEqualTo(ScenarioProvenanceService.Kind.DETERMINISTIC);
        assertThat(result.robotPlanAssembly()).isEqualTo(ASSEMBLY);
        verify(projects).findById(PROJECT); verifyNoMoreInteractions(projects);
        verify(scenarios).findScenario(PROJECT, scenario); verify(scenarios).findVersionById(PROJECT, version);
        verify(scenarios).hasDeterministicProvenance(PROJECT, version); verifyNoMoreInteractions(scenarios);
        if(!state.equals("PUBLISHED")) verify(preparation).hasUncompiledWork(PROJECT, version);
        verify(preparation).provenance(PROJECT, version); verifyNoMoreInteractions(preparation);
    }
    @Test void unfinishedWorkingContentNeverClaimsThePreviousProofAsCurrent() {
        when(preparation.hasUncompiledWork(PROJECT,version)).thenReturn(true);
        assertThat(read().kind()).isEqualTo(ScenarioProvenanceService.Kind.HISTORICAL);
        verify(preparation,never()).provenance(any(),any());
    }
    @ParameterizedTest @ValueSource(strings = {"hash", "previewHash", "missingJoin", "json", "project", "previewId", "actor",
            "version", "consumedScenario", "consumedVersion", "unconsumed", "plan", "catalog", "schema", "noAssembly", "noUnderstanding"})
    void incoherentEvidenceIsNeverClassifiedAsHistorical(String anomaly) {
        if (anomaly.equals("schema")) evidence = change(evidence, "schemaVersion", 99);
        if (anomaly.equals("noAssembly")) evidence = change(evidence, "assembly", null);
        if (anomaly.equals("noUnderstanding")) evidence = change(evidence, "understanding", null);
        String hash = CODEC.hash(evidence);
        provenance(evidence, anomaly.equals("json") ? "{}" : CODEC.encode(evidence), anomaly.equals("hash") ? "0".repeat(64) : hash,
                anomaly.equals("previewHash") ? "0".repeat(64) : hash, anomaly.equals("previewId") ? UUID.randomUUID() : evidence.id(),
                anomaly.equals("actor") ? new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.SIMULATED) : evidence.actor(),
                anomaly.equals("project") ? UUID.randomUUID() : PROJECT, anomaly.equals("version") ? UUID.randomUUID() : version,
                anomaly.equals("consumedScenario") ? UUID.randomUUID() : scenario, anomaly.equals("consumedVersion") ? UUID.randomUUID() : version,
                anomaly.equals("unconsumed") ? null : Instant.now());
        if (anomaly.equals("missingJoin")) when(preparation.provenance(PROJECT, version)).thenReturn(Optional.empty());
        if (anomaly.equals("plan")) version(RobotScenarioVersionPublicationStatus.DRAFT, "{}", CATALOG.configurationVersion());
        if (anomaly.equals("catalog")) version(RobotScenarioVersionPublicationStatus.DRAFT, CODEC.encode(ASSEMBLY.plan()), 999);
        assertThatThrownBy(this::read).isInstanceOf(PreviewException.class).hasMessage("SCENARIO_PROVENANCE_INTEGRITY_INVALID");
    }
    @ParameterizedTest @ValueSource(strings = {"project", "scenario", "version", "versionScenario", "versionProject"})
    void scopedLookupErrorsKeep404(String missing) {
        if (missing.equals("project")) when(projects.findById(PROJECT)).thenReturn(Optional.empty());
        if (missing.equals("scenario")) when(scenarios.findScenario(PROJECT, scenario)).thenReturn(Optional.empty());
        if (missing.equals("version")) when(scenarios.findVersionById(PROJECT, version)).thenReturn(Optional.empty());
        if (missing.startsWith("version") && !missing.equals("version")) when(scenarios.findVersionById(PROJECT, version)).thenReturn(Optional.of(
                new StoredRobotScenarioVersion(version, missing.equals("versionScenario") ? UUID.randomUUID() : scenario,
                        missing.equals("versionProject") ? UUID.randomUUID() : PROJECT, 1, "Description", "{}", null, null, 1,
                        RobotScenarioVersionPublicationStatus.DRAFT, null, null, Instant.now())));
        assertThatThrownBy(this::read).isInstanceOfSatisfying(PreviewException.class, e -> assertThat(e.status()).isEqualTo(404));
        verifyNoInteractions(preparation);
    }
    @Test void permissionRefusedBeforeAnyRead() {
        doThrow(new PreviewException(403, "PROJECT_PERMISSION_DENIED")).when(permissions).require(any(), any(), any());
        assertThatThrownBy(this::read).hasMessage("PROJECT_PERMISSION_DENIED"); verifyNoInteractions(projects, scenarios, preparation);
    }
    @Test void databaseFailureDoesNotBecomeHistorical() {
        when(preparation.provenance(PROJECT, version)).thenThrow(new DataAccessResourceFailureException("offline"));
        assertThatThrownBy(this::read).isInstanceOf(DataAccessResourceFailureException.class);
    }
    @Test void restContractAndErrorsAreAdditive() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new ScenarioProvenanceController(service)).setControllerAdvice(new ScenarioProvenanceExceptionHandler()).build();
        mvc.perform(get(url())).andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("DETERMINISTIC"))
                .andExpect(jsonPath("$.robotPlanAssembly.status").value("ASSEMBLED"));
        mvc.perform(get(url()).header("X-Actor-Id", ACTOR.id())).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CLIENT_IDENTITY_FORBIDDEN"));
        when(preparation.provenance(PROJECT, version)).thenReturn(Optional.empty());
        mvc.perform(get(url())).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SCENARIO_PROVENANCE_INTEGRITY_INVALID"));
        doThrow(new PreviewException(403, "PROJECT_PERMISSION_DENIED")).when(permissions).require(any(), any(), any());
        mvc.perform(get(url())).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PROJECT_PERMISSION_DENIED"));
    }
    String url() { return "/api/test-projects/" + PROJECT + "/scenarios/" + scenario + "/versions/" + version + "/provenance"; }
}
