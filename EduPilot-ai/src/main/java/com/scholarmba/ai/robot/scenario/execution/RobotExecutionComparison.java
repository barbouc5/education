package com.scholarmba.ai.robot.scenario.execution;

import com.scholarmba.ai.robot.scenario.persistence.RobotExecutionStatus;
import com.scholarmba.ai.robot.scenario.persistence.RobotExecutionReportType;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Immutable, read-only projection: it intentionally contains no parsed Robot report content. */
public record RobotExecutionComparison(ExecutionSnapshot left, ExecutionSnapshot right,
                                       List<Difference> differences, String summary) {
    public record ExecutionSnapshot(UUID id, UUID scenarioId, UUID scenarioVersionId, Integer scenarioVersionNumber,
                                    UUID environmentId, RobotExecutionStatus status, Instant queuedAt,
                                    Instant startedAt, Instant finishedAt, Long durationMillis,
                                    Long catalogConfigurationVersion, String robotPlanSha256,
                                    String robotSourceSha256, Integer exitCode, String errorMessage,
                                    List<ReportMetadata> reports) { }

    public record ReportMetadata(UUID id, RobotExecutionReportType reportType, String fileReference,
                                 String sha256, long byteSize, String availability) { }

    /** Values are strings solely to keep a stable, display-ready API shape for heterogeneous fields. */
    public record Difference(String field, String left, String right) { }
}
