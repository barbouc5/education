package com.scholarmba.ai.robot.scenario.persistence;

import java.time.Instant;
import java.util.UUID;

public record StoredRobotScenarioVersion(UUID id, UUID scenarioId, UUID projectId, int versionNumber,
                                         String businessDescription, String robotPlanJson, String robotSource,
                                         String robotSourceSha256, long catalogConfigurationVersion,
                                         RobotScenarioVersionPublicationStatus publicationStatus,
                                         String publishedSuiteReference, Instant publishedAt, Instant createdAt) { }
