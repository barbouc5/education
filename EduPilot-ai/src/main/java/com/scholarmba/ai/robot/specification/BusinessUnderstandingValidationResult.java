package com.scholarmba.ai.robot.specification;

import java.util.List;

public record BusinessUnderstandingValidationResult(
        String status,
        List<TestSpecificationIssue> issues,
        List<String> clarificationQuestions) {
    public BusinessUnderstandingValidationResult {
        issues = issues == null ? List.of() : List.copyOf(issues);
        clarificationQuestions = clarificationQuestions == null ? List.of() : List.copyOf(clarificationQuestions);
    }
    public boolean complete() { return "COMPLETE".equals(status) && issues.stream().noneMatch(TestSpecificationIssue::blocking); }
}
