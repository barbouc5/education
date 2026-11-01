package com.scholarmba.ai.robot.scenario.execution;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.scholarmba.ai.project.service.TestProjectService;
import com.scholarmba.ai.robot.execution.client.RobotRunnerClient;
import com.scholarmba.ai.robot.execution.dto.RobotExecutionResponse;
import com.scholarmba.ai.robot.execution.dto.VerifiedRobotExecutionSpec;
import com.scholarmba.ai.robot.execution.model.RobotReport;
import com.scholarmba.ai.robot.execution.model.RobotReportType;
import com.scholarmba.ai.robot.execution.model.RobotRunnerUnavailableException;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.scenario.service.RobotScenarioManagementException;
import com.scholarmba.ai.robot.service.RobotSuitePublisher;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VersionedRobotExecutionServiceTest {
    private static final UUID PROJECT = UUID.randomUUID(), SCENARIO = UUID.randomUUID(), VERSION = UUID.randomUUID();
    private static final UUID EXECUTION = UUID.randomUUID(), RUNNER_EXECUTION = UUID.randomUUID();
    private static final Instant QUEUED = Instant.parse("2026-10-17T12:00:00Z");
    private static final Instant STARTED = QUEUED.plusSeconds(1), FINISHED = QUEUED.plusSeconds(2);

    @Test void scenarioExecutionListChecksProjectScenarioLinkBeforeQueryingExecutions() {
        var repository = mock(RobotScenarioPersistenceRepository.class);
        when(repository.findScenario(PROJECT, SCENARIO)).thenReturn(Optional.empty());
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class),
                mock(RobotRunnerClient.class), mock(RobotSuitePublisher.class));

        assertThatThrownBy(() -> service.list(PROJECT, SCENARIO))
                .isInstanceOf(RobotScenarioManagementException.class)
                .hasMessageContaining("Scénario introuvable");
        verify(repository, never()).listExecutions(PROJECT, SCENARIO);
    }

    @Test void reportContentIsNotFetchedWhenExecutionDoesNotBelongToRequestedProject() {
        var repository = mock(RobotScenarioPersistenceRepository.class);
        var runner = mock(RobotRunnerClient.class);
        when(repository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.empty());
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), runner,
                mock(RobotSuitePublisher.class));

        assertThatThrownBy(() -> service.report(PROJECT, EXECUTION, RobotReportType.REPORT))
                .isInstanceOf(RobotScenarioManagementException.class)
                .hasMessageContaining("Exécution introuvable");
        verify(runner, never()).report(any(), any());
    }

    @Test void runnerRestartWithoutTrustedResultBecomesUnknownAndUnknownRemainsTerminal() {
        var repository = mock(RobotScenarioPersistenceRepository.class);
        var runner = mock(RobotRunnerClient.class);
        var queued = execution(RobotExecutionStatus.QUEUED);
        var unknown = execution(RobotExecutionStatus.UNKNOWN);
        when(repository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.of(queued));
        when(runner.get(RUNNER_EXECUTION)).thenThrow(new com.scholarmba.ai.robot.execution.model.RobotExecutionNotFoundException());
        when(repository.markUnknown(eq(PROJECT), eq(EXECUTION), anyString(), any())).thenReturn(Optional.of(unknown));
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), runner, mock(RobotSuitePublisher.class));
        assertThat(service.refresh(PROJECT, EXECUTION).status()).isEqualTo(RobotExecutionStatus.UNKNOWN);
        when(repository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.of(unknown));
        clearInvocations(runner);
        assertThat(service.refresh(PROJECT, EXECUTION)).isEqualTo(unknown);
        verifyNoInteractions(runner);
    }

    @Test void deterministicPublishedVersionUsesVerifiedRunnerContract() {
        var repository = mock(RobotScenarioPersistenceRepository.class);
        var runner = mock(RobotRunnerClient.class);
        var storage = mock(RobotSuitePublisher.class);
        var gate = mock(ScenarioExecutionAdmissionService.class);
        var projects = mock(TestProjectService.class);
        var context = mock(TestProjectService.ProjectEnvironmentContext.class);
        var environment = mock(com.scholarmba.ai.project.model.TestEnvironment.class);
        UUID environmentId = UUID.randomUUID(), claimId = UUID.randomUUID();
        var claim = new StoredRobotExecution(claimId, VERSION, PROJECT, environmentId, null,
                RobotExecutionStatus.STARTING, QUEUED, null, null, null, null, QUEUED, QUEUED);
        var bound = new StoredRobotExecution(claimId, VERSION, PROJECT, environmentId, claimId,
                RobotExecutionStatus.QUEUED, QUEUED, null, null, null, null, QUEUED, QUEUED);
        var admitted = new ScenarioExecutionAdmissionService.Admission("scenario.robot", "a".repeat(64), 42,
                List.of(new VerifiedRobotExecutionSpec.ResourceExpectation("common.robot", "b".repeat(64))),
                "sha256:" + "f".repeat(64));
        when(repository.findVersionById(PROJECT, VERSION)).thenReturn(Optional.of(version(RobotScenarioVersionPublicationStatus.PUBLISHED)));
        when(repository.hasDeterministicProvenance(PROJECT, VERSION)).thenReturn(true);
        when(gate.admit(PROJECT, SCENARIO, VERSION)).thenReturn(admitted);
        when(projects.resolveContext(PROJECT, environmentId, true)).thenReturn(context);
        when(context.environment()).thenReturn(environment); when(environment.runnerBaseUrl()).thenReturn("http://web");
        when(repository.claimExecution(any(), eq(VERSION), eq(PROJECT), eq(environmentId), eq("key"), any())).thenReturn(claim);
        when(runner.startVerified(any())).thenReturn(new RobotExecutionResponse(claimId, "scenario.robot",
                com.scholarmba.ai.robot.execution.model.RobotExecutionStatus.QUEUED, QUEUED, null, null, null, "queued"));
        when(repository.bindRunnerExecution(PROJECT, claimId, claimId)).thenReturn(Optional.of(bound));
        var service = new VersionedRobotExecutionService(repository, projects, runner, storage, gate);

        assertThat(service.start(PROJECT, SCENARIO, VERSION, environmentId, "key")).isEqualTo(bound);
        var specification = org.mockito.ArgumentCaptor.forClass(VerifiedRobotExecutionSpec.class);
        verify(runner).startVerified(specification.capture());
        assertThat(specification.getValue().authorizationId()).isEqualTo(claimId);
        assertThat(specification.getValue().suiteSha256()).isEqualTo("a".repeat(64));
        verify(runner, never()).start(anyString(), anyString());
    }

    @Test void obsoleteCatalogCannotReserveExecutionOrContactRunnerEvenWithReusedKey() {
        var repository = mock(RobotScenarioPersistenceRepository.class);
        var runner = mock(RobotRunnerClient.class);
        var projects = mock(TestProjectService.class);
        var gate = mock(ScenarioExecutionAdmissionService.class);
        var failure = new com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException(
                "La validation ne correspond pas à la version courante", "CATALOG_VALIDATION_OBSOLETE", 8L);
        when(repository.findVersionById(PROJECT, VERSION)).thenReturn(Optional.of(version(RobotScenarioVersionPublicationStatus.PUBLISHED)));
        when(repository.hasDeterministicProvenance(PROJECT, VERSION)).thenReturn(true);
        when(gate.admit(PROJECT, SCENARIO, VERSION)).thenThrow(failure);
        var service = new VersionedRobotExecutionService(repository, projects, runner, mock(RobotSuitePublisher.class), gate);
        UUID environmentId = UUID.randomUUID();
        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatThrownBy(() -> service.start(PROJECT, SCENARIO, VERSION, environmentId, "same-key"))
                    .isSameAs(failure);
        }
        verify(repository, never()).claimExecution(any(), any(), any(), any(), any(), any());
        verify(repository, never()).findByIdempotencyKey(any(), any());
        verify(repository, never()).markUnknown(any(), any(), any(), any());
        verifyNoInteractions(runner, projects);
    }

    @Test void rejectedAdmissionNeverCallsRunner() {
        var repository = mock(RobotScenarioPersistenceRepository.class);
        var runner = mock(RobotRunnerClient.class);
        var projects = mock(TestProjectService.class);
        var gate = mock(ScenarioExecutionAdmissionService.class);
        UUID environmentId = UUID.randomUUID();
        when(repository.findVersionById(PROJECT, VERSION)).thenReturn(Optional.of(version(RobotScenarioVersionPublicationStatus.PUBLISHED)));
        when(repository.hasDeterministicProvenance(PROJECT, VERSION)).thenReturn(true);
        when(gate.admit(PROJECT, SCENARIO, VERSION)).thenThrow(new com.scholarmba.ai.robot.preview.PreviewException(
                409, "SOURCE_PREPARATION_INTEGRITY_INVALID"));
        var service = new VersionedRobotExecutionService(repository, projects, runner, mock(RobotSuitePublisher.class), gate);

        assertThatThrownBy(() -> service.start(PROJECT, SCENARIO, VERSION, environmentId, "key"))
                .isInstanceOf(com.scholarmba.ai.robot.preview.PreviewException.class)
                .hasMessage("SOURCE_PREPARATION_INTEGRITY_INVALID");
        verifyNoInteractions(runner, projects);
    }

    @Test void refusesRunnerReportThatNoLongerMatchesPersistedIntegrityMetadata() {
        var repository = mock(RobotScenarioPersistenceRepository.class);
        var runner = mock(RobotRunnerClient.class);
        var execution = execution(RobotExecutionStatus.PASSED);
        when(repository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.of(execution));
        when(runner.report(RUNNER_EXECUTION, RobotReportType.REPORT)).thenReturn(report(RobotReportType.REPORT));
        when(repository.findReport(EXECUTION, RobotExecutionReportType.REPORT_HTML)).thenReturn(Optional.of(
                new StoredRobotExecutionReport(UUID.randomUUID(), EXECUTION, RobotExecutionReportType.REPORT_HTML,
                        "executions/runner/report.html", "0".repeat(64), 999, QUEUED)));
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), runner,
                mock(RobotSuitePublisher.class));

        assertThatThrownBy(() -> service.report(PROJECT, EXECUTION, RobotReportType.REPORT))
                .isInstanceOfSatisfying(RobotScenarioManagementException.class,
                        error -> assertThat(error.code()).isEqualTo("EXECUTION_REPORT_INTEGRITY_INVALID"));
    }

    @Test void rejectsDraftAndNeverCallsRunner() {
        var repository = mock(RobotScenarioPersistenceRepository.class); var runner = mock(RobotRunnerClient.class); var publisher = mock(RobotSuitePublisher.class);
        when(repository.findVersionById(PROJECT, VERSION)).thenReturn(Optional.of(version(RobotScenarioVersionPublicationStatus.DRAFT)));
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), runner, mock(RobotSuitePublisher.class));
        assertThatThrownBy(() -> service.start(PROJECT, SCENARIO, VERSION, UUID.randomUUID(), "key")).isInstanceOf(RobotScenarioManagementException.class);
        verifyNoInteractions(runner);
    }

    @Test void missingPublishedSourcePreventsRunnerStart() {
        var repository = mock(RobotScenarioPersistenceRepository.class); var runner = mock(RobotRunnerClient.class); var publisher = mock(RobotSuitePublisher.class);
        when(repository.findVersionById(PROJECT, VERSION)).thenReturn(Optional.of(version(RobotScenarioVersionPublicationStatus.PUBLISHED)));
        when(publisher.matchesPublishedContent(any(), any())).thenReturn(false);
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), runner, publisher);
        assertThatThrownBy(() -> service.start(PROJECT, SCENARIO, VERSION, UUID.randomUUID(), "key")).isInstanceOf(RobotScenarioManagementException.class);
        verifyNoInteractions(runner);
    }

    @Test void rejectsAnIdempotencyKeyReusedForAnotherEnvironmentWithoutStartingRunner() {
        var repository = mock(RobotScenarioPersistenceRepository.class);
        var runner = mock(RobotRunnerClient.class);
        var publisher = mock(RobotSuitePublisher.class);
        UUID requestedEnvironment = UUID.randomUUID();
        StoredRobotExecution existing = new StoredRobotExecution(EXECUTION, VERSION, PROJECT, UUID.randomUUID(),
                RUNNER_EXECUTION, RobotExecutionStatus.QUEUED, QUEUED, null, null, null, null, QUEUED, QUEUED);
        when(repository.findVersionById(PROJECT, VERSION)).thenReturn(Optional.of(version(RobotScenarioVersionPublicationStatus.PUBLISHED)));
        when(publisher.matchesPublishedContent(anyString(), anyString())).thenReturn(true);
        when(repository.claimExecution(any(), eq(VERSION), eq(PROJECT), eq(requestedEnvironment), anyString(), any()))
                .thenThrow(new DuplicateKeyException("duplicate key"));
        when(repository.findByIdempotencyKey(PROJECT, "same-key")).thenReturn(Optional.of(existing));
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), runner, publisher);

        assertThatThrownBy(() -> service.start(PROJECT, SCENARIO, VERSION, requestedEnvironment, "same-key"))
                .isInstanceOfSatisfying(RobotScenarioManagementException.class,
                        error -> assertThat(error.code()).isEqualTo("EXECUTION_IDEMPOTENCY_CONFLICT"));

        verify(runner, never()).start(anyString(), anyString());
    }

    @Test void returnsExistingExecutionForCompatibleIdempotentRetryWithoutStartingRunner() {
        var repository = mock(RobotScenarioPersistenceRepository.class);
        var runner = mock(RobotRunnerClient.class);
        var publisher = mock(RobotSuitePublisher.class);
        UUID environment = UUID.randomUUID();
        StoredRobotExecution existing = new StoredRobotExecution(EXECUTION, VERSION, PROJECT, environment,
                RUNNER_EXECUTION, RobotExecutionStatus.QUEUED, QUEUED, null, null, null, null, QUEUED, QUEUED);
        when(repository.findVersionById(PROJECT, VERSION)).thenReturn(Optional.of(version(RobotScenarioVersionPublicationStatus.PUBLISHED)));
        when(publisher.matchesPublishedContent(anyString(), anyString())).thenReturn(true);
        when(repository.claimExecution(any(), eq(VERSION), eq(PROJECT), eq(environment), anyString(), any()))
                .thenThrow(new DuplicateKeyException("duplicate key"));
        when(repository.findByIdempotencyKey(PROJECT, "same-key")).thenReturn(Optional.of(existing));
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), runner, publisher);

        assertThat(service.start(PROJECT, SCENARIO, VERSION, environment, "same-key")).isEqualTo(existing);

        verify(runner, never()).start(anyString(), anyString());
    }

    @Test void idempotentRetryOfUnknownExecutionNeverCallsRunnerAgain() {
        var repository = mock(RobotScenarioPersistenceRepository.class);
        var runner = mock(RobotRunnerClient.class);
        var publisher = mock(RobotSuitePublisher.class);
        UUID environment = UUID.randomUUID();
        StoredRobotExecution unknown = new StoredRobotExecution(EXECUTION, VERSION, PROJECT, environment,
                EXECUTION, RobotExecutionStatus.UNKNOWN, QUEUED, null, FINISHED, null,
                "Démarrage Runner ambigu ou indisponible", QUEUED, FINISHED);
        when(repository.findVersionById(PROJECT, VERSION))
                .thenReturn(Optional.of(version(RobotScenarioVersionPublicationStatus.PUBLISHED)));
        when(publisher.matchesPublishedContent(anyString(), anyString())).thenReturn(true);
        when(repository.claimExecution(any(), eq(VERSION), eq(PROJECT), eq(environment), eq("same-key"), any()))
                .thenThrow(new DuplicateKeyException("duplicate key"));
        when(repository.findByIdempotencyKey(PROJECT, "same-key")).thenReturn(Optional.of(unknown));
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), runner, publisher);

        assertThat(service.start(PROJECT, SCENARIO, VERSION, environment, "same-key")).isEqualTo(unknown);

        verify(repository).findByIdempotencyKey(PROJECT, "same-key");
        verify(runner, never()).start(anyString(), anyString());
        verify(runner, never()).startVerified(any());
    }

    @Test void terminalRefreshPersistsAllThreeReportMetadataWithCorrectTypesAndPaths() {
        Fixture fixture = terminalFixture();
        when(fixture.runner.report(eq(RUNNER_EXECUTION), any())).thenAnswer(i -> report(i.getArgument(1)));
        fixture.service.refresh(PROJECT, EXECUTION);
        verify(fixture.repository, times(3)).createReport(any(), eq(EXECUTION), fixture.types.capture(), fixture.paths.capture(), anyString(), fixture.sizes.capture());
        assertThat(fixture.types.getAllValues()).containsExactlyInAnyOrder(RobotExecutionReportType.REPORT_HTML, RobotExecutionReportType.LOG_HTML, RobotExecutionReportType.OUTPUT_XML);
        assertThat(fixture.paths.getAllValues()).containsExactlyInAnyOrder("executions/" + RUNNER_EXECUTION + "/report.html", "executions/" + RUNNER_EXECUTION + "/log.html", "executions/" + RUNNER_EXECUTION + "/output.xml");
        assertThat(fixture.sizes.getAllValues()).allMatch(size -> size > 0);
    }

    @Test void refreshAcceptsFailedRunnerResultWhenQueuedStateWasNotObservedRunning() {
        var repository = mock(RobotScenarioPersistenceRepository.class);
        var runner = mock(RobotRunnerClient.class);
        when(repository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.of(execution(RobotExecutionStatus.QUEUED)));
        when(runner.get(RUNNER_EXECUTION)).thenReturn(new RobotExecutionResponse(
                RUNNER_EXECUTION, "suite.robot", com.scholarmba.ai.robot.execution.model.RobotExecutionStatus.FAILED,
                QUEUED, STARTED, FINISHED, 1, "expected assertion failure"));
        when(repository.transitionExecution(PROJECT, EXECUTION, RobotExecutionStatus.FAILED,
                STARTED, FINISHED, 1, "expected assertion failure"))
                .thenReturn(execution(RobotExecutionStatus.FAILED));
        when(runner.report(eq(RUNNER_EXECUTION), any())).thenAnswer(i -> report(i.getArgument(1)));
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), runner, mock(RobotSuitePublisher.class));

        StoredRobotExecution result = service.refresh(PROJECT, EXECUTION);

        assertThat(result.status()).isEqualTo(RobotExecutionStatus.FAILED);
        verify(repository).transitionExecution(PROJECT, EXECUTION, RobotExecutionStatus.FAILED,
                STARTED, FINISHED, 1, "expected assertion failure");
        verify(runner, never()).start(anyString(), anyString());
        verify(repository, times(3)).createReport(any(), eq(EXECUTION), any(), anyString(), anyString(), anyLong());
    }

    @Test void refreshDoesNotTransitionOrStartAnotherExecutionWhenRunnerIsUnavailable() {
        var repository = mock(RobotScenarioPersistenceRepository.class);
        var runner = mock(RobotRunnerClient.class);
        when(repository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.of(execution(RobotExecutionStatus.QUEUED)));
        when(runner.get(RUNNER_EXECUTION)).thenThrow(new RobotRunnerUnavailableException("Runner unavailable"));
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), runner, mock(RobotSuitePublisher.class));

        assertThatThrownBy(() -> service.refresh(PROJECT, EXECUTION))
                .isInstanceOf(RobotRunnerUnavailableException.class);

        verify(repository, never()).transitionExecution(any(), any(), any(), any(), any(), any(), any());
        verify(runner, never()).start(anyString(), anyString());
    }

    @Test void unavailableReportIsLoggedAndDoesNotPreventOtherMetadata() {
        Fixture fixture = terminalFixture();
        when(fixture.runner.report(RUNNER_EXECUTION, RobotReportType.REPORT)).thenThrow(unavailable404());
        when(fixture.runner.report(RUNNER_EXECUTION, RobotReportType.LOG)).thenReturn(report(RobotReportType.LOG));
        when(fixture.runner.report(RUNNER_EXECUTION, RobotReportType.OUTPUT)).thenReturn(report(RobotReportType.OUTPUT));
        ListAppender<ILoggingEvent> logs = attachLogs();
        fixture.service.refresh(PROJECT, EXECUTION);
        verify(fixture.repository, times(2)).createReport(any(), eq(EXECUTION), fixture.types.capture(), anyString(), anyString(), anyLong());
        assertThat(fixture.types.getAllValues()).containsExactlyInAnyOrder(RobotExecutionReportType.LOG_HTML, RobotExecutionReportType.OUTPUT_XML);
        assertThat(logs.list).anySatisfy(event -> {
            assertThat(event.getFormattedMessage()).contains("executionId=" + EXECUTION, "runnerExecutionId=" + RUNNER_EXECUTION, "reportType=REPORT", "exceptionType=" + RobotRunnerUnavailableException.class.getName(), "httpStatus=404");
            assertThat(event.getFormattedMessage()).doesNotContain("private-token");
        });
    }

    @Test void secondRefreshPersistsMissingReportWhileDuplicateKeysRemainIdempotent() {
        Fixture fixture = terminalFixture(); Set<RobotExecutionReportType> stored = EnumSet.noneOf(RobotExecutionReportType.class);
        when(fixture.repository.createReport(any(), eq(EXECUTION), any(), anyString(), anyString(), anyLong())).thenAnswer(i -> {
            if (!stored.add(i.getArgument(2))) throw new DuplicateKeyException("already stored"); return null;
        });
        when(fixture.runner.report(RUNNER_EXECUTION, RobotReportType.REPORT)).thenThrow(new RobotRunnerUnavailableException("temporary")).thenReturn(report(RobotReportType.REPORT));
        when(fixture.runner.report(RUNNER_EXECUTION, RobotReportType.LOG)).thenReturn(report(RobotReportType.LOG));
        when(fixture.runner.report(RUNNER_EXECUTION, RobotReportType.OUTPUT)).thenReturn(report(RobotReportType.OUTPUT));
        fixture.service.refresh(PROJECT, EXECUTION); fixture.service.refresh(PROJECT, EXECUTION);
        assertThat(stored).containsExactlyInAnyOrder(RobotExecutionReportType.REPORT_HTML, RobotExecutionReportType.LOG_HTML, RobotExecutionReportType.OUTPUT_XML);
        verify(fixture.runner, times(2)).report(RUNNER_EXECUTION, RobotReportType.REPORT);
    }

    @Test void nonDuplicateJdbcFailureIsLoggedRatherThanBeingTreatedAsIdempotence() {
        Fixture fixture = terminalFixture();
        when(fixture.runner.report(eq(RUNNER_EXECUTION), any())).thenAnswer(i -> report(i.getArgument(1)));
        when(fixture.repository.createReport(any(), eq(EXECUTION), any(), anyString(), anyString(), anyLong())).thenThrow(new DataIntegrityViolationException("check constraint"));
        ListAppender<ILoggingEvent> logs = attachLogs(); fixture.service.refresh(PROJECT, EXECUTION);
        assertThat(logs.list).allSatisfy(event -> assertThat(event.getFormattedMessage()).contains("exceptionType=" + DataIntegrityViolationException.class.getName()));
    }

    @Test void historyUsesProjectScopedFiltersAndStableRequestedSort() {
        var repository = mock(RobotScenarioPersistenceRepository.class);
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), mock(RobotRunnerClient.class), mock(RobotSuitePublisher.class));
        when(repository.countExecutionHistory(eq(PROJECT), eq(SCENARIO), eq(VERSION), any(), eq(RobotExecutionStatus.FAILED), any(), any())).thenReturn(1L);
        when(repository.listExecutionHistory(eq(PROJECT), eq(SCENARIO), eq(VERSION), any(), eq(RobotExecutionStatus.FAILED), any(), any(), eq("finishedAt"), eq(false), eq(25), eq(0))).thenReturn(List.of(execution(RobotExecutionStatus.FAILED)));

        RobotExecutionHistoryPage result = service.history(PROJECT, SCENARIO, VERSION, null, RobotExecutionStatus.FAILED,
                QUEUED, FINISHED, 0, 25, "finishedAt,desc");

        assertThat(result.totalElements()).isEqualTo(1); assertThat(result.content()).hasSize(1); assertThat(result.sort()).isEqualTo("finishedAt,desc");
        verify(repository).countExecutionHistory(eq(PROJECT), eq(SCENARIO), eq(VERSION), isNull(), eq(RobotExecutionStatus.FAILED), eq(QUEUED), eq(FINISHED));
    }

    @Test void historyRejectsInvalidDateRangeAndSort() {
        var service = new VersionedRobotExecutionService(mock(RobotScenarioPersistenceRepository.class), mock(TestProjectService.class), mock(RobotRunnerClient.class), mock(RobotSuitePublisher.class));
        assertThatThrownBy(() -> service.history(PROJECT, null, null, null, null, FINISHED, QUEUED, 0, 25, "queuedAt,desc"))
                .isInstanceOf(RobotScenarioManagementException.class);
        assertThatThrownBy(() -> service.history(PROJECT, null, null, null, null, null, null, 0, 25, "errorMessage,asc"))
                .isInstanceOf(RobotScenarioManagementException.class);
    }

    @Test void compareReadsPersistedFactsWithoutRefreshingOrMutating() {
        var repository = mock(RobotScenarioPersistenceRepository.class);
        var runner = mock(RobotRunnerClient.class);
        UUID rightId = UUID.randomUUID(); UUID v2 = UUID.randomUUID();
        StoredRobotExecution left = execution(RobotExecutionStatus.PASSED);
        StoredRobotExecution right = new StoredRobotExecution(rightId, v2, PROJECT, UUID.randomUUID(), UUID.randomUUID(),
                RobotExecutionStatus.FAILED, QUEUED.plusSeconds(10), STARTED.plusSeconds(10), FINISHED.plusSeconds(11), 1,
                "expected failure", QUEUED, QUEUED);
        when(repository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.of(left));
        when(repository.findExecution(PROJECT, rightId)).thenReturn(Optional.of(right));
        when(repository.findVersionById(PROJECT, VERSION)).thenReturn(Optional.of(version(RobotScenarioVersionPublicationStatus.PUBLISHED)));
        when(repository.findVersionById(PROJECT, v2)).thenReturn(Optional.of(new StoredRobotScenarioVersion(v2, SCENARIO, PROJECT,
                2, "v2", "{\"name\":\"v2\"}", "source v2", "b".repeat(64), 4L,
                RobotScenarioVersionPublicationStatus.PUBLISHED, "v2.robot", QUEUED, QUEUED)));
        when(repository.listReports(EXECUTION)).thenReturn(List.of(new StoredRobotExecutionReport(UUID.randomUUID(), EXECUTION,
                RobotExecutionReportType.REPORT_HTML, "executions/left/report.html", "c".repeat(64), 12L, QUEUED)));
        when(repository.listReports(rightId)).thenReturn(List.of());
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), runner, mock(RobotSuitePublisher.class));

        RobotExecutionComparison comparison = service.compare(PROJECT, EXECUTION, rightId);

        assertThat(comparison.left().durationMillis()).isEqualTo(1_000L);
        assertThat(comparison.right().durationMillis()).isEqualTo(2_000L);
        assertThat(comparison.differences()).extracting(RobotExecutionComparison.Difference::field)
                .contains("id", "status", "scenarioVersionId", "environmentId", "robotPlanSha256", "robotSourceSha256", "reports");
        assertThat(comparison.right().reports()).isEmpty();
        verifyNoInteractions(runner);
        verify(repository, never()).transitionExecution(any(), any(), any(), any(), any(), any(), any());
        verify(repository, never()).createExecution(any(), any(), any(), any(), any(), any());
    }

    @Test void compareRejectsSameIdAndHidesExecutionOutsideProject() {
        var repository = mock(RobotScenarioPersistenceRepository.class);
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), mock(RobotRunnerClient.class), mock(RobotSuitePublisher.class));
        assertThatThrownBy(() -> service.compare(PROJECT, EXECUTION, EXECUTION))
                .isInstanceOfSatisfying(RobotScenarioManagementException.class,
                        error -> assertThat(error.code()).isEqualTo("EXECUTION_COMPARISON_INVALID"));
        when(repository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.of(execution(RobotExecutionStatus.UNKNOWN)));
        when(repository.findExecution(PROJECT, UUID.randomUUID())).thenReturn(Optional.empty());
        UUID outside = UUID.randomUUID(); when(repository.findExecution(PROJECT, outside)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.compare(PROJECT, EXECUTION, outside))
                .isInstanceOfSatisfying(RobotScenarioManagementException.class,
                        error -> assertThat(error.code()).isEqualTo("EXECUTION_NOT_FOUND"));
    }

    @Test void compareKeepsNullDatesAndOnlyReportsPersistedDifferences() {
        var repository = mock(RobotScenarioPersistenceRepository.class); UUID secondId = UUID.randomUUID();
        StoredRobotExecution first = new StoredRobotExecution(EXECUTION, VERSION, PROJECT, UUID.randomUUID(), null,
                RobotExecutionStatus.UNKNOWN, QUEUED, null, null, null, null, QUEUED, QUEUED);
        StoredRobotExecution second = new StoredRobotExecution(secondId, VERSION, PROJECT, first.environmentId(), null,
                RobotExecutionStatus.UNKNOWN, QUEUED, null, null, null, null, QUEUED, QUEUED);
        when(repository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.of(first));
        when(repository.findExecution(PROJECT, secondId)).thenReturn(Optional.of(second));
        when(repository.findVersionById(PROJECT, VERSION)).thenReturn(Optional.of(version(RobotScenarioVersionPublicationStatus.PUBLISHED)));
        when(repository.listReports(any())).thenReturn(List.of());
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), mock(RobotRunnerClient.class), mock(RobotSuitePublisher.class));

        RobotExecutionComparison comparison = service.compare(PROJECT, EXECUTION, secondId);

        assertThat(comparison.left().durationMillis()).isNull();
        assertThat(comparison.right().durationMillis()).isNull();
        assertThat(comparison.differences()).extracting(RobotExecutionComparison.Difference::field).containsExactly("id");
    }

    @Test void replayPassedCreatesLinkedExecutionWithoutMutatingOriginOrReports() {
        var repository = mock(RobotScenarioPersistenceRepository.class);
        var projects = mock(TestProjectService.class); var runner = mock(RobotRunnerClient.class); var publisher = mock(RobotSuitePublisher.class);
        UUID replayId = UUID.randomUUID(); UUID replayRunnerId = UUID.randomUUID(); UUID environment = UUID.randomUUID();
        StoredRobotExecution source = new StoredRobotExecution(EXECUTION, VERSION, PROJECT, environment, RUNNER_EXECUTION,
                RobotExecutionStatus.PASSED, QUEUED, STARTED, FINISHED, 0, null, QUEUED, QUEUED);
        StoredRobotExecution claim = new StoredRobotExecution(replayId, VERSION, PROJECT, environment, null,
                RobotExecutionStatus.STARTING, QUEUED, null, null, null, null, QUEUED, QUEUED, EXECUTION);
        StoredRobotExecution queued = new StoredRobotExecution(replayId, VERSION, PROJECT, environment, replayRunnerId,
                RobotExecutionStatus.QUEUED, QUEUED, null, null, null, null, QUEUED, QUEUED, EXECUTION);
        var context = mock(TestProjectService.ProjectEnvironmentContext.class);
        var targetEnvironment = mock(com.scholarmba.ai.project.model.TestEnvironment.class);
        when(context.environment()).thenReturn(targetEnvironment); when(targetEnvironment.runnerBaseUrl()).thenReturn("http://target");
        when(repository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.of(source));
        when(repository.findVersionById(PROJECT, VERSION)).thenReturn(Optional.of(version(RobotScenarioVersionPublicationStatus.PUBLISHED)));
        when(projects.resolveContext(PROJECT, environment, true)).thenReturn(context);
        when(publisher.matchesPublishedContent("scenario-x.robot", "source")).thenReturn(true);
        when(repository.claimReplayExecution(any(), eq(VERSION), eq(PROJECT), eq(environment), eq(EXECUTION), eq("replay-key"), any())).thenReturn(claim);
        when(runner.start("scenario-x.robot", "http://target")).thenReturn(new RobotExecutionResponse(replayRunnerId, "scenario-x.robot", com.scholarmba.ai.robot.execution.model.RobotExecutionStatus.QUEUED, QUEUED, null, null, null, null));
        when(repository.bindRunnerExecution(PROJECT, replayId, replayRunnerId)).thenReturn(Optional.of(queued));
        var service = new VersionedRobotExecutionService(repository, projects, runner, publisher);

        var result = service.replay(PROJECT, EXECUTION, "replay-key");

        assertThat(result.created()).isTrue();
        assertThat(result.execution().replayedFromExecutionId()).isEqualTo(EXECUTION);
        verify(repository, never()).transitionExecution(eq(PROJECT), eq(EXECUTION), any(), any(), any(), any(), any());
        verify(repository, never()).createReport(any(), eq(EXECUTION), any(), anyString(), anyString(), anyLong());
    }

    @Test void replayFailedWithSameKeyReturnsExistingReplayWithoutCallingRunner() {
        var repository = mock(RobotScenarioPersistenceRepository.class); var runner = mock(RobotRunnerClient.class); var publisher = mock(RobotSuitePublisher.class);
        UUID environment = UUID.randomUUID(); UUID replayId = UUID.randomUUID();
        StoredRobotExecution source = new StoredRobotExecution(EXECUTION, VERSION, PROJECT, environment, RUNNER_EXECUTION,
                RobotExecutionStatus.FAILED, QUEUED, STARTED, FINISHED, 1, "expected", QUEUED, QUEUED);
        StoredRobotExecution existing = new StoredRobotExecution(replayId, VERSION, PROJECT, environment, UUID.randomUUID(),
                RobotExecutionStatus.QUEUED, QUEUED, null, null, null, null, QUEUED, QUEUED, EXECUTION);
        when(repository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.of(source));
        when(repository.findVersionById(PROJECT, VERSION)).thenReturn(Optional.of(version(RobotScenarioVersionPublicationStatus.PUBLISHED)));
        when(publisher.matchesPublishedContent("scenario-x.robot", "source")).thenReturn(true);
        when(repository.claimReplayExecution(any(), eq(VERSION), eq(PROJECT), eq(environment), eq(EXECUTION), eq("same-key"), any()))
                .thenThrow(new DuplicateKeyException("duplicate"));
        when(repository.findByIdempotencyKey(PROJECT, "same-key")).thenReturn(Optional.of(existing));
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), runner, publisher);

        var result = service.replay(PROJECT, EXECUTION, "same-key");

        assertThat(result.created()).isFalse(); assertThat(result.execution()).isEqualTo(existing);
        verifyNoInteractions(runner);
    }

    @Test void replayRejectsActiveUnknownAndNonMatchingIdempotencyWithoutStartingRunner() {
        for (RobotExecutionStatus forbidden : List.of(RobotExecutionStatus.STARTING, RobotExecutionStatus.QUEUED,
                RobotExecutionStatus.RUNNING, RobotExecutionStatus.UNKNOWN, RobotExecutionStatus.ERROR, RobotExecutionStatus.TIMED_OUT)) {
            var repository = mock(RobotScenarioPersistenceRepository.class); var runner = mock(RobotRunnerClient.class);
            when(repository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.of(execution(forbidden)));
            var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), runner, mock(RobotSuitePublisher.class));
            assertThatThrownBy(() -> service.replay(PROJECT, EXECUTION, "key-" + forbidden))
                    .isInstanceOfSatisfying(RobotScenarioManagementException.class,
                            error -> assertThat(error.code()).isEqualTo("EXECUTION_REPLAY_SOURCE_STATE_FORBIDDEN"));
            verifyNoInteractions(runner);
        }

        var repository = mock(RobotScenarioPersistenceRepository.class); var runner = mock(RobotRunnerClient.class); var publisher = mock(RobotSuitePublisher.class); UUID environment = UUID.randomUUID();
        StoredRobotExecution source = new StoredRobotExecution(EXECUTION, VERSION, PROJECT, environment, RUNNER_EXECUTION,
                RobotExecutionStatus.PASSED, QUEUED, STARTED, FINISHED, 0, null, QUEUED, QUEUED);
        StoredRobotExecution classic = new StoredRobotExecution(UUID.randomUUID(), VERSION, PROJECT, environment, RUNNER_EXECUTION,
                RobotExecutionStatus.QUEUED, QUEUED, null, null, null, null, QUEUED, QUEUED);
        when(repository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.of(source));
        when(repository.findVersionById(PROJECT, VERSION)).thenReturn(Optional.of(version(RobotScenarioVersionPublicationStatus.PUBLISHED)));
        when(publisher.matchesPublishedContent("scenario-x.robot", "source")).thenReturn(true);
        when(repository.claimReplayExecution(any(), eq(VERSION), eq(PROJECT), eq(environment), eq(EXECUTION), eq("conflict"), any())).thenThrow(new DuplicateKeyException("duplicate"));
        when(repository.findByIdempotencyKey(PROJECT, "conflict")).thenReturn(Optional.of(classic));
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), runner, publisher);
        assertThatThrownBy(() -> service.replay(PROJECT, EXECUTION, "conflict"))
                .isInstanceOfSatisfying(RobotScenarioManagementException.class, error -> assertThat(error.code()).isEqualTo("EXECUTION_IDEMPOTENCY_CONFLICT"));
        verifyNoInteractions(runner);
    }

    @Test void replayRejectsForeignSourceAndDraftVersionWithoutStartingRunner() {
        var missingRepository = mock(RobotScenarioPersistenceRepository.class); var missingRunner = mock(RobotRunnerClient.class);
        when(missingRepository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.empty());
        var missingService = new VersionedRobotExecutionService(missingRepository, mock(TestProjectService.class), missingRunner, mock(RobotSuitePublisher.class));
        assertThatThrownBy(() -> missingService.replay(PROJECT, EXECUTION, "missing"))
                .isInstanceOfSatisfying(RobotScenarioManagementException.class, error -> assertThat(error.code()).isEqualTo("EXECUTION_NOT_FOUND"));
        verifyNoInteractions(missingRunner);

        var repository = mock(RobotScenarioPersistenceRepository.class); var runner = mock(RobotRunnerClient.class);
        StoredRobotExecution source = new StoredRobotExecution(EXECUTION, VERSION, PROJECT, UUID.randomUUID(), RUNNER_EXECUTION,
                RobotExecutionStatus.PASSED, QUEUED, STARTED, FINISHED, 0, null, QUEUED, QUEUED);
        when(repository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.of(source));
        when(repository.findVersionById(PROJECT, VERSION)).thenReturn(Optional.of(version(RobotScenarioVersionPublicationStatus.DRAFT)));
        var service = new VersionedRobotExecutionService(repository, mock(TestProjectService.class), runner, mock(RobotSuitePublisher.class));
        assertThatThrownBy(() -> service.replay(PROJECT, EXECUTION, "draft"))
                .isInstanceOfSatisfying(RobotScenarioManagementException.class, error -> assertThat(error.code()).isEqualTo("SCENARIO_VERSION_NOT_PUBLISHED"));
        verifyNoInteractions(runner);
    }

    @Test void replayAmbiguousRunnerFailureMarksOnlyTheNewReplayUnknown() {
        var repository = mock(RobotScenarioPersistenceRepository.class); var projects = mock(TestProjectService.class);
        var runner = mock(RobotRunnerClient.class); var publisher = mock(RobotSuitePublisher.class);
        UUID environment = UUID.randomUUID(); UUID replayId = UUID.randomUUID();
        StoredRobotExecution source = new StoredRobotExecution(EXECUTION, VERSION, PROJECT, environment, RUNNER_EXECUTION,
                RobotExecutionStatus.PASSED, QUEUED, STARTED, FINISHED, 0, null, QUEUED, QUEUED);
        StoredRobotExecution claim = new StoredRobotExecution(replayId, VERSION, PROJECT, environment, null,
                RobotExecutionStatus.STARTING, QUEUED, null, null, null, null, QUEUED, QUEUED, EXECUTION);
        var context = mock(TestProjectService.ProjectEnvironmentContext.class); var target = mock(com.scholarmba.ai.project.model.TestEnvironment.class);
        when(context.environment()).thenReturn(target); when(target.runnerBaseUrl()).thenReturn("http://target");
        when(repository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.of(source));
        when(repository.findVersionById(PROJECT, VERSION)).thenReturn(Optional.of(version(RobotScenarioVersionPublicationStatus.PUBLISHED)));
        when(projects.resolveContext(PROJECT, environment, true)).thenReturn(context);
        when(publisher.matchesPublishedContent("scenario-x.robot", "source")).thenReturn(true);
        when(repository.claimReplayExecution(any(), eq(VERSION), eq(PROJECT), eq(environment), eq(EXECUTION), eq("ambiguous"), any())).thenReturn(claim);
        when(runner.start("scenario-x.robot", "http://target")).thenThrow(new RobotRunnerUnavailableException("temporary"));
        var service = new VersionedRobotExecutionService(repository, projects, runner, publisher);

        assertThatThrownBy(() -> service.replay(PROJECT, EXECUTION, "ambiguous")).isInstanceOf(RobotRunnerUnavailableException.class);

        verify(repository).markUnknown(eq(PROJECT), eq(replayId), anyString(), any());
        verify(repository, never()).markUnknown(eq(PROJECT), eq(EXECUTION), anyString(), any());
    }

    private static Fixture terminalFixture() {
        var repository = mock(RobotScenarioPersistenceRepository.class); var runner = mock(RobotRunnerClient.class);
        when(repository.findExecution(PROJECT, EXECUTION)).thenReturn(Optional.of(execution(RobotExecutionStatus.QUEUED)));
        when(runner.get(RUNNER_EXECUTION)).thenReturn(new RobotExecutionResponse(RUNNER_EXECUTION, "suite.robot", com.scholarmba.ai.robot.execution.model.RobotExecutionStatus.PASSED, QUEUED, STARTED, FINISHED, 0, "passed"));
        when(repository.transitionExecution(eq(PROJECT), eq(EXECUTION), eq(RobotExecutionStatus.PASSED), eq(STARTED), eq(FINISHED), eq(0), any())).thenReturn(execution(RobotExecutionStatus.PASSED));
        return new Fixture(new VersionedRobotExecutionService(repository, mock(TestProjectService.class), runner, mock(RobotSuitePublisher.class)), repository, runner);
    }
    private static ListAppender<ILoggingEvent> attachLogs() { Logger logger = (Logger) LoggerFactory.getLogger(VersionedRobotExecutionService.class); ListAppender<ILoggingEvent> appender = new ListAppender<>(); appender.start(); logger.addAppender(appender); return appender; }
    private static RobotReport report(RobotReportType type) { return new RobotReport(("content-" + type).getBytes(StandardCharsets.UTF_8), type); }
    private static RobotRunnerUnavailableException unavailable404() { return new RobotRunnerUnavailableException("private-token", HttpClientErrorException.create(HttpStatus.NOT_FOUND, "not found", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8)); }
    private static StoredRobotExecution execution(RobotExecutionStatus status) { return new StoredRobotExecution(EXECUTION, VERSION, PROJECT, UUID.randomUUID(), RUNNER_EXECUTION, status, QUEUED, STARTED, status.terminal() ? FINISHED : null, status.terminal() ? 0 : null, null, QUEUED, QUEUED); }
    private static StoredRobotScenarioVersion version(RobotScenarioVersionPublicationStatus status) { return new StoredRobotScenarioVersion(VERSION, SCENARIO, PROJECT, 1, "d", "{}", "source", "a".repeat(64), 3, status, status == RobotScenarioVersionPublicationStatus.PUBLISHED ? "scenario-x.robot" : null, status == RobotScenarioVersionPublicationStatus.PUBLISHED ? Instant.EPOCH : null, Instant.EPOCH); }
    private record Fixture(VersionedRobotExecutionService service, RobotScenarioPersistenceRepository repository, RobotRunnerClient runner, org.mockito.ArgumentCaptor<RobotExecutionReportType> types, org.mockito.ArgumentCaptor<String> paths, org.mockito.ArgumentCaptor<Long> sizes) {
        private Fixture(VersionedRobotExecutionService service, RobotScenarioPersistenceRepository repository, RobotRunnerClient runner) { this(service, repository, runner, org.mockito.ArgumentCaptor.forClass(RobotExecutionReportType.class), org.mockito.ArgumentCaptor.forClass(String.class), org.mockito.ArgumentCaptor.forClass(Long.class)); }
    }
}
