import { RobotPlan } from './robot-scenario.models';
import { AssembledRobotPlan } from './robot-specification.models';
import { isAssembled } from './robot-scenario-workflow.models';

export type ScenarioVersionProvenance = { projectId: string; scenarioId: string; versionId: string; generationMode?: string } & (
  { kind: 'HISTORICAL'; robotPlanAssembly: null } | { kind: 'DETERMINISTIC'; robotPlanAssembly: AssembledRobotPlan }
);
export function isScenarioVersionProvenance(value: unknown, projectId: string, scenarioId: string, versionId: string): value is ScenarioVersionProvenance {
  if (!value || typeof value !== 'object') return false;
  const p = value as Record<string, unknown>;
  return p.projectId === projectId && p.scenarioId === scenarioId && p.versionId === versionId &&
    (p.kind === 'HISTORICAL' && p.robotPlanAssembly === null || p.kind === 'DETERMINISTIC' &&
      isAssembled(p.robotPlanAssembly) && p.robotPlanAssembly.projectId === projectId);
}
/** Presentation parsing only; never rebuilds a plan or confers an authorization. */
export function persistedRobotPlan(value: string): RobotPlan | undefined {
  try {
    const p: unknown = JSON.parse(value);
    if (!p || typeof p !== 'object') return undefined;
    const plan = p as Record<string, unknown>;
    if (typeof plan.schemaVersion !== 'string' || typeof plan.name !== 'string' || !Array.isArray(plan.steps) ||
      !plan.steps.every((s: unknown) => !!s && typeof s === 'object' && typeof (s as Record<string, unknown>).keyword === 'string' &&
        Array.isArray((s as Record<string, unknown>).arguments) && ((s as Record<string, unknown>).arguments as unknown[]).every(a => typeof a === 'string'))) return undefined;
    return p as RobotPlan;
  } catch { return undefined; }
}
export function sameRobotPlan(a: RobotPlan, b: RobotPlan): boolean {
  return a.schemaVersion === b.schemaVersion && a.name === b.name && a.steps.length === b.steps.length &&
    a.steps.every((step, i) => step.keyword === b.steps[i].keyword && step.arguments.length === b.steps[i].arguments.length &&
      step.arguments.every((arg, j) => arg === b.steps[i].arguments[j]));
}
