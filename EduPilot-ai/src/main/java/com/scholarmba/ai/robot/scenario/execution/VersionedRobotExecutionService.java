package com.scholarmba.ai.robot.scenario.execution;

import com.scholarmba.ai.project.service.TestProjectService;
import com.scholarmba.ai.robot.execution.client.RobotRunnerClient;
import com.scholarmba.ai.robot.execution.dto.RobotExecutionResponse;
import com.scholarmba.ai.robot.execution.model.RobotReport;
import com.scholarmba.ai.robot.execution.model.RobotReportType;
import com.scholarmba.ai.robot.scenario.persistence.*;
import com.scholarmba.ai.robot.scenario.service.RobotScenarioManagementException;
import com.scholarmba.ai.robot.service.RobotSuitePublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Versioned path; legacy /api/robot-executions remains unchanged. */
@Service
public class VersionedRobotExecutionService {
    private static final Logger log = LoggerFactory.getLogger(VersionedRobotExecutionService.class);
    private final RobotScenarioPersistenceRepository repository;
    private final TestProjectService projects;
    private final RobotRunnerClient runner;
    private final RobotSuitePublisher publisher;
    public VersionedRobotExecutionService(RobotScenarioPersistenceRepository repository, TestProjectService projects, RobotRunnerClient runner, RobotSuitePublisher publisher) {
        this.repository=repository; this.projects=projects; this.runner=runner; this.publisher=publisher;
    }
    public StoredRobotExecution start(UUID projectId, UUID scenarioId, UUID versionId, UUID environmentId, String idempotencyKey) {
        var version=repository.findVersionById(projectId,versionId).orElseThrow(()->error("SCENARIO_VERSION_NOT_FOUND","Version introuvable"));
        if(!version.scenarioId().equals(scenarioId)) throw error("SCENARIO_VERSION_NOT_FOUND","Version introuvable");
        return launch(projectId, version, environmentId, idempotencyKey, null).execution();
    }
    /** Explicit replay only: active or ambiguous sources are never launched again automatically. */
    public ReplayResult replay(UUID projectId, UUID sourceExecutionId, String idempotencyKey) {
        StoredRobotExecution source = get(projectId, sourceExecutionId);
        if (source.status() != RobotExecutionStatus.PASSED && source.status() != RobotExecutionStatus.FAILED) {
            throw error("EXECUTION_REPLAY_SOURCE_STATE_FORBIDDEN", "Seules les exécutions PASSED ou FAILED peuvent être rejouées");
        }
        StoredRobotScenarioVersion version = repository.findVersionById(projectId, source.scenarioVersionId())
                .orElseThrow(() -> error("SCENARIO_VERSION_NOT_FOUND", "Version introuvable"));
        LaunchResult launch = launch(projectId, version, source.environmentId(), idempotencyKey, source.id());
        return new ReplayResult(launch.execution(), launch.created());
    }
    private LaunchResult launch(UUID projectId, StoredRobotScenarioVersion version, UUID environmentId,
                                String idempotencyKey, UUID replayedFromExecutionId) {
        var context=projects.resolveContext(projectId, environmentId, true);
        if(version.publicationStatus()!=RobotScenarioVersionPublicationStatus.PUBLISHED || version.publishedSuiteReference()==null)
            throw error("SCENARIO_VERSION_NOT_PUBLISHED","La version doit être publiée");
        if (!publisher.matchesPublishedContent(version.publishedSuiteReference(), version.robotSource()))
            throw error("SCENARIO_PUBLISHED_SOURCE_MISSING","La suite publiée ne correspond plus à la version immuable");
        // The suite reference originates only from the server publication workflow.
        StoredRobotExecution claim;
        try {
            claim = replayedFromExecutionId == null
                    ? repository.claimExecution(UUID.randomUUID(), version.id(), projectId, environmentId, idempotencyKey, Instant.now())
                    : repository.claimReplayExecution(UUID.randomUUID(), version.id(), projectId, environmentId,
                            replayedFromExecutionId, idempotencyKey, Instant.now());
        }
        catch (DataIntegrityViolationException duplicate) {
            StoredRobotExecution existing = repository.findByIdempotencyKey(projectId,idempotencyKey)
                    .orElseThrow(()->error("EXECUTION_IDEMPOTENCY_CONFLICT","Conflit d'idempotence"));
            if (!existing.scenarioVersionId().equals(version.id()) || !existing.environmentId().equals(environmentId)
                    || !Objects.equals(existing.replayedFromExecutionId(), replayedFromExecutionId)) {
                throw error("EXECUTION_IDEMPOTENCY_CONFLICT","La clé d'idempotence est déjà associée à une autre demande");
            }
            return new LaunchResult(existing, false);
        }
        try {
            RobotExecutionResponse started=runner.start(version.publishedSuiteReference(), context.environment().runnerBaseUrl());
            return new LaunchResult(repository.bindRunnerExecution(projectId,claim.id(),started.id()).orElse(claim), true);
        } catch (RuntimeException exception) {
            repository.markUnknown(projectId,claim.id(),"Démarrage Runner ambigu ou indisponible",Instant.now());
            throw exception;
        }
    }
    public record ReplayResult(StoredRobotExecution execution, boolean created) { }
    private record LaunchResult(StoredRobotExecution execution, boolean created) { }
    public StoredRobotExecution refresh(UUID projectId, UUID executionId) {
        StoredRobotExecution stored=repository.findExecution(projectId,executionId).orElseThrow(()->error("EXECUTION_NOT_FOUND","Exécution introuvable"));
        RobotExecutionResponse state=runner.get(stored.runnerExecutionId());
        RobotExecutionStatus target=RobotExecutionStatus.valueOf(state.status().name());
        StoredRobotExecution updated=repository.transitionExecution(projectId,executionId,target,state.startedAt(),state.finishedAt(),state.exitCode(),safe(state.message()));
        if(updated.status().terminal()) captureReports(updated);
        return updated;
    }
    public StoredRobotExecution get(UUID projectId, UUID executionId) { return repository.findExecution(projectId,executionId).orElseThrow(()->error("EXECUTION_NOT_FOUND","Exécution introuvable")); }
    public List<StoredRobotExecution> list(UUID projectId, UUID scenarioId) { return repository.listExecutions(projectId,scenarioId); }
    public RobotExecutionHistoryPage history(UUID projectId, UUID scenarioId, UUID versionId, UUID environmentId,
                                             RobotExecutionStatus status, Instant from, Instant to,
                                             int page, int size, String sort) {
        if (from != null && to != null && from.isAfter(to)) throw error("EXECUTION_HISTORY_FILTER_INVALID", "La période est invalide");
        String[] parts = sort.split(",", -1);
        String field = parts[0]; boolean ascending = parts.length == 1 || "asc".equalsIgnoreCase(parts[1]);
        if (parts.length > 2 || !(field.equals("queuedAt") || field.equals("startedAt") || field.equals("finishedAt") || field.equals("status"))
                || (parts.length == 2 && !("asc".equalsIgnoreCase(parts[1]) || "desc".equalsIgnoreCase(parts[1]))))
            throw error("EXECUTION_HISTORY_FILTER_INVALID", "Tri d’historique invalide");
        long total = repository.countExecutionHistory(projectId, scenarioId, versionId, environmentId, status, from, to);
        return new RobotExecutionHistoryPage(repository.listExecutionHistory(projectId, scenarioId, versionId, environmentId,
                status, from, to, field, ascending, size, page * size), page, size, total, field + "," + (ascending ? "asc" : "desc"));
    }
    /** Read-only comparison. Every repository lookup is project-scoped before it is exposed. */
    public RobotExecutionComparison compare(UUID projectId, UUID leftId, UUID rightId) {
        if (leftId.equals(rightId)) throw error("EXECUTION_COMPARISON_INVALID", "Les deux exécutions doivent être distinctes");
        StoredRobotExecution left = get(projectId, leftId);
        StoredRobotExecution right = get(projectId, rightId);
        RobotExecutionComparison.ExecutionSnapshot leftSnapshot = comparisonSnapshot(projectId, left);
        RobotExecutionComparison.ExecutionSnapshot rightSnapshot = comparisonSnapshot(projectId, right);
        List<RobotExecutionComparison.Difference> differences = differences(leftSnapshot, rightSnapshot);
        String summary = differences.isEmpty() ? "Aucune différence persistée." : differences.size()
                + " différence(s) persistée(s) : " + differences.stream().map(RobotExecutionComparison.Difference::field).reduce((a, b) -> a + ", " + b).orElse("");
        return new RobotExecutionComparison(leftSnapshot, rightSnapshot, List.copyOf(differences), summary);
    }
    public List<StoredRobotExecutionReport> reports(UUID projectId, UUID executionId) { get(projectId,executionId); return repository.listReports(executionId); }
    public RobotReport report(UUID projectId, UUID executionId, RobotReportType type) { StoredRobotExecution e=get(projectId,executionId); if(!e.status().terminal()) throw error("EXECUTION_NOT_TERMINAL","Rapport indisponible"); RobotReport report=runner.report(e.runnerExecutionId(),type); storeReport(e,report); return report; }
    private void captureReports(StoredRobotExecution execution) {
        for (RobotReportType type : RobotReportType.values()) {
            try {
                storeReport(execution, runner.report(execution.runnerExecutionId(), type));
            } catch (RuntimeException exception) {
                log.warn("robot_execution_report_capture_failed executionId={} runnerExecutionId={} reportType={} exceptionType={} httpStatus={}",
                        execution.id(), execution.runnerExecutionId(), type.name(),
                        exception.getClass().getName(), httpStatus(exception));
            }
        }
    }
    private void storeReport(StoredRobotExecution execution, RobotReport report) {
        try { repository.createReport(UUID.randomUUID(),execution.id(),RobotExecutionReportType.valueOf(report.type().name()+"_"+(report.type()==RobotReportType.OUTPUT?"XML":"HTML")), "executions/"+execution.runnerExecutionId()+"/"+report.type().fileName(), sha(report.content()),report.content().length); }
        catch(DuplicateKeyException ignored) { /* report type already persisted by an earlier refresh */ }
    }
    private static Integer httpStatus(Throwable exception) {
        for (Throwable current = exception; current != null; current = current.getCause()) {
            if (current instanceof HttpStatusCodeException http) return http.getStatusCode().value();
        }
        return null;
    }
    private RobotExecutionComparison.ExecutionSnapshot comparisonSnapshot(UUID projectId, StoredRobotExecution execution) {
        StoredRobotScenarioVersion version = repository.findVersionById(projectId, execution.scenarioVersionId())
                .orElseThrow(() -> error("SCENARIO_VERSION_NOT_FOUND", "Version introuvable"));
        List<RobotExecutionComparison.ReportMetadata> reports = repository.listReports(execution.id()).stream()
                .map(report -> new RobotExecutionComparison.ReportMetadata(report.id(), report.reportType(),
                        report.fileReference(), report.sha256(), report.byteSize(), "PERSISTED_METADATA"))
                .toList();
        Long duration = execution.startedAt() == null || execution.finishedAt() == null ? null
                : Math.max(0L, Duration.between(execution.startedAt(), execution.finishedAt()).toMillis());
        return new RobotExecutionComparison.ExecutionSnapshot(execution.id(), version.scenarioId(), version.id(),
                version.versionNumber(), execution.environmentId(), execution.status(), execution.queuedAt(),
                execution.startedAt(), execution.finishedAt(), duration, version.catalogConfigurationVersion(),
                sha(version.robotPlanJson().getBytes(StandardCharsets.UTF_8)), version.robotSourceSha256(),
                execution.exitCode(), truncate(execution.errorMessage()), reports);
    }
    private static List<RobotExecutionComparison.Difference> differences(RobotExecutionComparison.ExecutionSnapshot left,
                                                                           RobotExecutionComparison.ExecutionSnapshot right) {
        List<RobotExecutionComparison.Difference> result = new ArrayList<>();
        difference(result, "id", left.id(), right.id());
        difference(result, "scenarioId", left.scenarioId(), right.scenarioId());
        difference(result, "scenarioVersionId", left.scenarioVersionId(), right.scenarioVersionId());
        difference(result, "scenarioVersionNumber", left.scenarioVersionNumber(), right.scenarioVersionNumber());
        difference(result, "environmentId", left.environmentId(), right.environmentId());
        difference(result, "status", left.status(), right.status());
        difference(result, "queuedAt", left.queuedAt(), right.queuedAt());
        difference(result, "startedAt", left.startedAt(), right.startedAt());
        difference(result, "finishedAt", left.finishedAt(), right.finishedAt());
        difference(result, "durationMillis", left.durationMillis(), right.durationMillis());
        difference(result, "catalogConfigurationVersion", left.catalogConfigurationVersion(), right.catalogConfigurationVersion());
        difference(result, "robotPlanSha256", left.robotPlanSha256(), right.robotPlanSha256());
        difference(result, "robotSourceSha256", left.robotSourceSha256(), right.robotSourceSha256());
        difference(result, "exitCode", left.exitCode(), right.exitCode());
        difference(result, "errorMessage", left.errorMessage(), right.errorMessage());
        difference(result, "reports", left.reports(), right.reports());
        return result;
    }
    private static void difference(List<RobotExecutionComparison.Difference> result, String field, Object left, Object right) {
        if (!Objects.equals(left, right)) result.add(new RobotExecutionComparison.Difference(field, display(left), display(right)));
    }
    private static String display(Object value) { return value == null ? null : String.valueOf(value); }
    private static String truncate(String value) { return value == null || value.length() <= 1000 ? value : value.substring(0, 1000); }
    private static String safe(String value){return value==null?null:value.length()<=2000?value:value.substring(0,2000);}
    private static String sha(byte[] b){try{return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}catch(Exception e){throw new IllegalStateException(e);}}
    private static RobotScenarioManagementException error(String c,String m){return new RobotScenarioManagementException(c,m);}
}
