package com.scholarmba.ai.robot.specification;

import java.util.List;

/** LLM proposal only; it is never a Robot plan until deterministic validation succeeds. */
public record BusinessTestSpecification(
        String intent,
        List<String> preconditions,
        List<BusinessTestStep> steps,
        List<String> testData,
        List<String> assertions,
        List<String> ambiguities,
        List<String> assumptions,
        List<String> keywordCandidates
) {
    public BusinessTestSpecification {
        preconditions = preconditions == null ? List.of() : List.copyOf(preconditions);
        steps = steps == null ? List.of() : List.copyOf(steps);
        testData = testData == null ? List.of() : List.copyOf(testData);
        assertions = assertions == null ? List.of() : List.copyOf(assertions);
        ambiguities = ambiguities == null ? List.of() : List.copyOf(ambiguities);
        assumptions = assumptions == null ? List.of() : List.copyOf(assumptions);
        keywordCandidates = keywordCandidates == null ? List.of() : List.copyOf(keywordCandidates);
    }
}
