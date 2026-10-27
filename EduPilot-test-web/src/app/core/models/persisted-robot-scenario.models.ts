export type PersistedScenarioStatus = 'ACTIVE' | 'ARCHIVED';
export type PersistedScenarioPublicationStatus = 'DRAFT' | 'PUBLISHED';

export interface PersistedRobotScenario { id: string; projectId: string; businessName: string; status: PersistedScenarioStatus; createdAt: string; updatedAt: string; }
export interface PersistedRobotScenarioVersionSummary { id: string; versionNumber: number; catalogConfigurationVersion: number; publicationStatus: PersistedScenarioPublicationStatus; publishedSuiteReference: string | null; publishedAt: string | null; createdAt: string; }
export interface PersistedRobotScenarioVersion extends PersistedRobotScenarioVersionSummary {
  scenarioId: string; projectId: string; businessDescription: string; robotPlanJson: string; robotSource: string | null; robotSourceSha256: string | null;
}
export interface ScenarioDraftStep { keyword: string; arguments: string[]; }
export interface ScenarioDraft { baseVersionId: string; businessDescription: string; name: string; steps: ScenarioDraftStep[]; }

export function draftFromVersion(version: PersistedRobotScenarioVersion): ScenarioDraft {
  const plan = JSON.parse(version.robotPlanJson) as { name?: unknown; steps?: unknown };
  if (typeof plan.name !== 'string' || !Array.isArray(plan.steps)) throw new Error('Plan Robot enregistré invalide.');
  const steps = plan.steps.map((step) => {
    const value = step as { keyword?: unknown; arguments?: unknown };
    if (typeof value.keyword !== 'string' || !Array.isArray(value.arguments) || !value.arguments.every((a) => typeof a === 'string')) {
      throw new Error('Étape Robot enregistrée invalide.');
    }
    return { keyword: value.keyword, arguments: [...value.arguments] };
  });
  return { baseVersionId: version.id, businessDescription: version.businessDescription, name: plan.name, steps };
}
