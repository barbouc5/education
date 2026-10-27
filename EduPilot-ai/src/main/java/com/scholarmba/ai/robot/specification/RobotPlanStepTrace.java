package com.scholarmba.ai.robot.specification;

import java.util.List;

/** Trace from one ordered business step to one Robot instruction; related business steps may share its index. */
public record RobotPlanStepTrace(
        int businessStepIndex,
        int robotStepIndex,
        BusinessCapabilityType capabilityType,
        String keywordName,
        String ruleId,
        List<BusinessAssertionReference> assertionReferences) {
    public RobotPlanStepTrace {
        assertionReferences = assertionReferences == null ? List.of() : List.copyOf(assertionReferences);
    }
}
