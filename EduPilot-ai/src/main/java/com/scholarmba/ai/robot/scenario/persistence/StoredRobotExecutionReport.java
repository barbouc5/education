package com.scholarmba.ai.robot.scenario.persistence;

import java.time.Instant;
import java.util.UUID;

public record StoredRobotExecutionReport(UUID id, UUID executionId, RobotExecutionReportType reportType,
                                         String fileReference, String sha256, long byteSize, Instant createdAt) { }
