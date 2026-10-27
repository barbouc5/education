package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.robot.specification.RobotPlanAssemblyResult;

/** Only the initial, coherent analysis refusal carries display diagnostics. */
public final class RobotPlanPreviewNotAssembledException extends PreviewException {
    private final RobotPlanPreviewAnalysis analysis;
    private final RobotPlanAssemblyResult assembly;

    public RobotPlanPreviewNotAssembledException(RobotPlanPreviewAnalysis analysis, RobotPlanAssemblyResult assembly) {
        super(409, "PREVIEW_NOT_ASSEMBLED");
        if (analysis == null || analysis.generationAllowed() || assembly == null
                || assembly.status() != com.scholarmba.ai.robot.specification.RobotPlanAssemblyStatus.NOT_ASSEMBLED
                || assembly.plan() != null || !assembly.traces().isEmpty())
            throw new IllegalArgumentException("Incoherent preview refusal");
        this.analysis = analysis;
        this.assembly = assembly;
    }

    public RobotPlanPreviewAnalysis analysis() { return analysis; }
    public RobotPlanAssemblyResult assembly() { return assembly; }
}
