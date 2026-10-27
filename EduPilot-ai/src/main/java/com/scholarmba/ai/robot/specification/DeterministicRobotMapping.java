package com.scholarmba.ai.robot.specification;

import java.util.List;
import java.util.UUID;

/** Validated, ordered capability-to-keyword mapping for later deterministic assembly. */
public record DeterministicRobotMapping(
        String scenarioName,
        UUID projectId,
        long catalogConfigurationVersion,
        String registryVersion,
        String mappingRulesetVersion,
        List<DeterministicScenarioDefinition.Step> structuredSteps,
        List<BusinessToRobotMappingService.ResolvedStep> resolvedSteps,
        List<RobotPlanStepTrace> traces) {
    public DeterministicRobotMapping {
        structuredSteps = List.copyOf(structuredSteps);
        resolvedSteps = List.copyOf(resolvedSteps);
        traces = List.copyOf(traces);
    }
}
