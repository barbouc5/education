package com.scholarmba.ai.robot.specification;

import java.util.List;

/** Semantic capability requested by one business step, before any Robot catalog binding. */
public record BusinessCapabilityRequest(
        int stepIndex,
        BusinessCapabilityType type,
        String target,
        List<String> arguments) {
    public BusinessCapabilityRequest {
        arguments = arguments == null ? List.of() : List.copyOf(arguments);
    }
}
