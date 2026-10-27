package com.scholarmba.ai.robot.specification;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.scholarmba.ai.robot.model.RobotPlan;
import java.util.List;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Additive preview contract. It never represents publication or execution authorization. */
public record RobotPlanAssemblyResult(
        RobotPlanAssemblyStatus status,
        @JsonInclude(JsonInclude.Include.ALWAYS) RobotPlan plan,
        UUID projectId,
        long catalogConfigurationVersion,
        String registryVersion,
        String mappingRulesetVersion,
        List<RobotPlanStepTrace> traces,
        List<RobotPlanAssemblyIssue> diagnostics) {
    public RobotPlanAssemblyResult {
        Objects.requireNonNull(status, "Le statut d'assemblage est obligatoire");
        traces = traces == null ? List.of() : List.copyOf(traces);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        if (status == RobotPlanAssemblyStatus.ASSEMBLED) {
            if (plan == null || !diagnostics.isEmpty() || plan.steps() == null || !hasCompleteTraceCoverage(plan.steps().size(), traces))
                throw new IllegalArgumentException("Un assemblage réussi exige un plan et une trace complets sans diagnostic d'échec");
            Objects.requireNonNull(projectId, "Le projet d'un plan assemblé est obligatoire");
        } else if (plan != null || !traces.isEmpty()) {
            throw new IllegalArgumentException("Un assemblage refusé ne doit exposer aucun plan ni trace partiels");
        }
    }

    private static boolean hasCompleteTraceCoverage(int planSize, List<RobotPlanStepTrace> traces) {
        Set<Integer> coveredRobotSteps = new HashSet<>();
        Set<Integer> coveredBusinessSteps = new HashSet<>();
        for (RobotPlanStepTrace trace : traces) {
            if (trace.businessStepIndex() < 0 || !coveredBusinessSteps.add(trace.businessStepIndex())
                    || trace.robotStepIndex() < 0 || trace.robotStepIndex() >= planSize) return false;
            coveredRobotSteps.add(trace.robotStepIndex());
        }
        if (coveredRobotSteps.size() != planSize) return false;
        for (int index = 0; index < planSize; index++) if (!coveredRobotSteps.contains(index)) return false;
        return true;
    }

    public static RobotPlanAssemblyResult refused(UUID projectId, long catalogVersion,
                                                   String registryVersion, String rulesetVersion,
                                                   List<RobotPlanAssemblyIssue> diagnostics) {
        return new RobotPlanAssemblyResult(RobotPlanAssemblyStatus.NOT_ASSEMBLED, null, projectId,
                catalogVersion, registryVersion, rulesetVersion, List.of(), diagnostics);
    }
}
