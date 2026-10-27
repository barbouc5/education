package com.scholarmba.ai.robot.specification;

/** Non-sensitive reason why a deterministic Robot plan could not be assembled. */
public record RobotPlanAssemblyIssue(String code, Integer businessStepIndex,
                                     BusinessAssertionReference assertionReference,
                                     String message) {
    public RobotPlanAssemblyIssue(String code, Integer businessStepIndex, String message) {
        this(code, businessStepIndex, null, message);
    }
}
