import { PersistedRobotScenario, PersistedRobotScenarioVersionSummary } from '../../core/models/persisted-robot-scenario.models';
import { VersionedRobotExecution } from '../../core/models/versioned-robot-execution.models';
import { ScenarioVersionProvenance } from '../../core/models/scenario-provenance.models';
import { RobotCatalogEligibility } from '../../core/models/robot-catalog.models';
import { ScenarioPreparationAudits } from '../../core/models/robot-scenario-workflow.models';

export type ScenarioWorkflowFilter = 'ALL' | 'PASSED' | 'FAILED' | 'BLOCKED' | 'DRAFT';
export type WorkflowStepState = 'COMPLETED' | 'IN_PROGRESS' | 'BLOCKED' | 'NOT_STARTED' | 'NOT_APPLICABLE' | 'UNKNOWN';
export type ScenarioWorkflowAction = 'VALIDATION' | 'PUBLICATION' | 'EXECUTION' | 'EDIT';

export interface ScenarioWorkflowItem {
  scenario: PersistedRobotScenario;
  versions: PersistedRobotScenarioVersionSummary[] | null;
  executions: VersionedRobotExecution[] | null;
}

export interface ScenarioWorkflowStep {
  id: string;
  label: string;
  state: WorkflowStepState;
  detail: string;
  diagnostic?: string;
  date?: string | null;
  action?: ScenarioWorkflowAction;
}

export interface ScenarioWorkflowDetails {
  steps: ScenarioWorkflowStep[];
  creationMode: string;
  currentStage: string;
  loaded: boolean;
}

export type WorkflowRead<T> = { kind: 'AVAILABLE'; value: T } | { kind: 'UNAVAILABLE'; code: string; message: string };
export interface ScenarioWorkflowEvidence {
  provenance: WorkflowRead<ScenarioVersionProvenance> | null;
  audits: WorkflowRead<ScenarioPreparationAudits> | null;
  eligibility: WorkflowRead<RobotCatalogEligibility>;
  reports: WorkflowRead<import('../../core/models/versioned-robot-execution.models').VersionedExecutionReport[]> | null;
}
