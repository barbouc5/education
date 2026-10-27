package com.scholarmba.ai.robot.specification;

/** Additive, per-step explanation of deterministic business-to-Robot mapping. */
public record RobotStepMappingDiagnostic(
        int stepIndex,
        Status status,
        BusinessCapabilityRequest capability,
        String keywordName,
        String ruleId,
        String message) {

    public enum Status {
        MAPPED,
        CAPABILITY_MISSING,
        AMBIGUOUS,
        ARGUMENT_INVALID,
        NOT_EVALUATED
    }
}
