package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.robot.specification.*;
import java.util.List;

/** HTTP projection of one completed analysis; not part of the persisted evidence or its hash. */
public record RobotPlanPreviewAnalysis(BusinessTestUnderstanding understanding, String understandingStatus,
        String mappingStatus, String mappingDiagnosticStatus, boolean generationAllowed,
        List<TestSpecificationIssue> issues, List<String> clarificationQuestions,
        List<String> mappingRuleIds, List<RobotStepMappingDiagnostic> mappingDiagnostics) {
    public static RobotPlanPreviewAnalysis from(TestSpecificationAnalysisService.AnalysisEvidence evidence) {
        var response = evidence.response();
        return new RobotPlanPreviewAnalysis(evidence.understanding(), response.understandingStatus(),
                response.mappingStatus(), response.mappingDiagnosticStatus(), response.generationAllowed(),
                response.issues(), response.clarificationQuestions(), response.mappingRuleIds(), response.mappingDiagnostics());
    }
}
