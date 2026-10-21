package com.scholarmba.ai.robot.scenario.persistence;

import java.time.Instant;
import java.util.UUID;

public record StoredRobotScenario(UUID id, UUID projectId, String businessName, RobotScenarioStatus status,
                                  UUID ownerUserId, Instant createdAt, Instant updatedAt) { }
