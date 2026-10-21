package com.scholarmba.ai.robot.specification;

import java.util.List;

/** Semantic, Robot-independent understanding produced by an analysis model. */
public record BusinessTestUnderstanding(
        String intent,
        List<String> preconditions,
        List<BusinessStep> steps,
        List<String> testData,
        List<String> assertions,
        List<String> ambiguities,
        List<String> clarificationQuestions,
        List<String> assumptions,
        List<String> missingInformation) {
    public BusinessTestUnderstanding {
        preconditions = preconditions == null ? List.of() : List.copyOf(preconditions);
        steps = steps == null ? List.of() : List.copyOf(steps);
        testData = testData == null ? List.of() : List.copyOf(testData);
        assertions = assertions == null ? List.of() : List.copyOf(assertions);
        ambiguities = ambiguities == null ? List.of() : List.copyOf(ambiguities);
        clarificationQuestions = clarificationQuestions == null ? List.of() : List.copyOf(clarificationQuestions);
        assumptions = assumptions == null ? List.of() : List.copyOf(assumptions);
        missingInformation = missingInformation == null ? List.of() : List.copyOf(missingInformation);
    }

    public record BusinessStep(String action, List<String> data, String assertion) {
        public BusinessStep { data = data == null ? List.of() : List.copyOf(data); }
    }
}
