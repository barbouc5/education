package com.scholarmba.ai.robot.specification;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.UUID;

public record TestSpecificationResponse(UUID projectId, long catalogConfigurationVersion,
                                        BusinessTestSpecification specification,
                                        List<KeywordCandidateResponse> keywordCandidates,
                                        List<TestSpecificationIssue> issues,
                                        boolean generationAllowed,
                                        String understandingStatus,
                                        String mappingStatus,
                                        List<String> clarificationQuestions,
                                        List<String> mappingRuleIds,
                                        boolean ragEnabled, int retrievedKnowledgeCount,
                                        List<String> retrievedKnowledgeIds, long retrievalDurationMs,
                                        String mappingDiagnosticStatus,
                                        List<RobotStepMappingDiagnostic> mappingDiagnostics,
                                        @JsonInclude(JsonInclude.Include.NON_NULL)
                                        RobotPlanAssemblyResult robotPlanAssembly) {
    public TestSpecificationResponse(UUID projectId, long catalogConfigurationVersion,
                                     BusinessTestSpecification specification,
                                     List<KeywordCandidateResponse> keywordCandidates,
                                     List<TestSpecificationIssue> issues,
                                     boolean generationAllowed) {
        this(projectId, catalogConfigurationVersion, specification, keywordCandidates, issues,
                generationAllowed, "LEGACY", generationAllowed ? "MAPPED" : "BLOCKED", List.of(), List.of(),
                false, 0, List.of(), 0, generationAllowed ? "MAPPED" : "NOT_EVALUATED", List.of(), null);
    }
    /** Source-compatible constructor for callers of the 6.1.2 semantic API. */
    public TestSpecificationResponse(UUID projectId, long catalogConfigurationVersion,
                                     BusinessTestSpecification specification,
                                     List<KeywordCandidateResponse> keywordCandidates,
                                     List<TestSpecificationIssue> issues,
                                     boolean generationAllowed, String understandingStatus,
                                     String mappingStatus, List<String> clarificationQuestions) {
        this(projectId, catalogConfigurationVersion, specification, keywordCandidates, issues,
                generationAllowed, understandingStatus, mappingStatus, clarificationQuestions, List.of(),
                false, 0, List.of(), 0, mappingStatus, List.of(), null);
    }
    /** Source-compatible constructor for the 6.1.3 response contract. */
    public TestSpecificationResponse(UUID projectId, long catalogConfigurationVersion, BusinessTestSpecification specification,
                                     List<KeywordCandidateResponse> keywordCandidates, List<TestSpecificationIssue> issues,
                                     boolean generationAllowed, String understandingStatus, String mappingStatus,
                                     List<String> clarificationQuestions, List<String> mappingRuleIds) {
        this(projectId, catalogConfigurationVersion, specification, keywordCandidates, issues, generationAllowed,
                understandingStatus, mappingStatus, clarificationQuestions, mappingRuleIds,
                false, 0, List.of(), 0, mappingStatus, List.of(), null);
    }
    /** Source-compatible constructor for the 6.3.2 per-step diagnostic contract. */
    public TestSpecificationResponse(UUID projectId, long catalogConfigurationVersion,
                                     BusinessTestSpecification specification,
                                     List<KeywordCandidateResponse> keywordCandidates,
                                     List<TestSpecificationIssue> issues,
                                     boolean generationAllowed, String understandingStatus,
                                     String mappingStatus, List<String> clarificationQuestions,
                                     List<String> mappingRuleIds, boolean ragEnabled,
                                     int retrievedKnowledgeCount, List<String> retrievedKnowledgeIds,
                                     long retrievalDurationMs, String mappingDiagnosticStatus,
                                     List<RobotStepMappingDiagnostic> mappingDiagnostics) {
        this(projectId, catalogConfigurationVersion, specification, keywordCandidates, issues,
                generationAllowed, understandingStatus, mappingStatus, clarificationQuestions,
                mappingRuleIds, ragEnabled, retrievedKnowledgeCount, retrievedKnowledgeIds,
                retrievalDurationMs, mappingDiagnosticStatus, mappingDiagnostics, null);
    }
    public TestSpecificationResponse {
        keywordCandidates = keywordCandidates == null ? List.of() : List.copyOf(keywordCandidates);
        issues = issues == null ? List.of() : List.copyOf(issues);
        clarificationQuestions = clarificationQuestions == null ? List.of() : List.copyOf(clarificationQuestions);
        mappingRuleIds = mappingRuleIds == null ? List.of() : List.copyOf(mappingRuleIds);
        retrievedKnowledgeIds = retrievedKnowledgeIds == null ? List.of() : List.copyOf(retrievedKnowledgeIds);
        mappingDiagnosticStatus = mappingDiagnosticStatus == null ? mappingStatus : mappingDiagnosticStatus;
        mappingDiagnostics = mappingDiagnostics == null ? List.of() : List.copyOf(mappingDiagnostics);
    }
    public record KeywordCandidateResponse(String name, List<Argument> arguments, long catalogConfigurationVersion) {
        public KeywordCandidateResponse { arguments = List.copyOf(arguments); }
    }
    public record Argument(String name, String type, boolean required, int maxLength, List<String> allowedValues) {
        public Argument { allowedValues = List.copyOf(allowedValues); }
    }
}
