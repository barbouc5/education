// Compile-only contracts. Never imported by the application or executed as a test script.
import { AssembledRobotPlan, NotAssembledRobotPlan, RobotPlanAssemblyResult } from './robot-specification.models';
import { CreateDraftFromPreviewRequest, RobotPlanPreviewReceipt, CoherentRobotPlanPreviewReceipt, RobotPlanPreviewDiagnosticResponse } from './robot-scenario-workflow.models';
import { StartVersionedExecutionRequest } from './versioned-robot-execution.models';
import { RobotReportType } from './robot-execution.models';

declare const assembled: AssembledRobotPlan;
declare const refused: NotAssembledRobotPlan;
declare const result: RobotPlanAssemblyResult;
declare const legacyReceipt: RobotPlanPreviewReceipt;
declare const diagnostic: RobotPlanPreviewDiagnosticResponse;

// @ts-expect-error An old receipt without analysis cannot enter the coherent path.
const coherentFromLegacy: CoherentRobotPlanPreviewReceipt = legacyReceipt;
// @ts-expect-error A diagnostic refusal is never a consumable preview receipt.
const receiptFromRefusal: RobotPlanPreviewReceipt = diagnostic;
// @ts-expect-error A refusal cannot contain an executable plan.
const refusalWithPlan: RobotPlanPreviewDiagnosticResponse = { ...diagnostic, robotPlanAssembly: assembled };

// @ts-expect-error A refused assembly cannot carry a Robot plan.
const refusedWithPlan: NotAssembledRobotPlan = { ...refused, plan: assembled.plan };
// @ts-expect-error A refused assembly cannot carry executable traces.
const refusedWithTraces: NotAssembledRobotPlan = { ...refused, traces: assembled.traces };
// @ts-expect-error A successful assembly must carry a non-null plan.
const assembledWithoutPlan: AssembledRobotPlan = { ...assembled, plan: null };
// @ts-expect-error DRAFT creation accepts preview metadata, never a Robot plan.
const draftWithPlan: CreateDraftFromPreviewRequest = { previewId: 'p', businessName: 'n', businessDescription: 'd', plan: assembled.plan };
// @ts-expect-error Versioned launch does not accept a client suite name.
const launchWithSuite: StartVersionedExecutionRequest = { environmentId: 'e', idempotencyKey: 'k', suite: 'other.robot' };
// @ts-expect-error Persistent metadata types are not report URL suffixes.
const invalidReport: RobotReportType = 'REPORT_HTML';

function narrowAssembly(value: RobotPlanAssemblyResult): void {
  if (value.status === 'NOT_ASSEMBLED') {
    const plan: null = value.plan;
    const traces: [] = value.traces;
    void plan; void traces;
  } else {
    const name: string = value.plan.name;
    void name;
  }
}
void result; void narrowAssembly;
