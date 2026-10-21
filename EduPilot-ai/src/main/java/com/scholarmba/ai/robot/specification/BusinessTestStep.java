package com.scholarmba.ai.robot.specification;

import java.util.List;

/** Action, supplied data and expected outcome remain distinct by contract. */
public record BusinessTestStep(String action, List<String> data, String assertion, String keywordCandidate) {
    public BusinessTestStep { data = data == null ? List.of() : List.copyOf(data); }
}
