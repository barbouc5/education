import { PersistedScenarioPublicationStatus } from './persisted-robot-scenario.models';
import { RobotPlan } from './robot-scenario.models';
import {
  BusinessTestUnderstanding, BusinessUnderstandingValidationResult, RobotPlanAssemblyResult,
  AssembledRobotPlan, NotAssembledRobotPlan, TestSpecificationResponse
} from './robot-specification.models';

/** Server-supplied identity in audit responses; never an input to a mutation. */
export interface WorkflowActorIdentity { id: string; origin: 'SIMULATED' | 'AUTHENTICATED'; }

export interface RobotPlanPreviewReceipt {
  previewId: string;
  expiresAt: string;
  robotPlanAssembly: RobotPlanAssemblyResult;
  /** Absent from older servers. Never synthesize it with a second /analyze call. */
  analysis?: RobotPlanPreviewAnalysis;
}

export type RobotPlanPreviewAnalysis = Pick<TestSpecificationResponse,
  'understandingStatus' | 'mappingStatus' | 'mappingDiagnosticStatus' | 'generationAllowed' |
  'issues' | 'clarificationQuestions' | 'mappingRuleIds' | 'mappingDiagnostics'> & {
    understanding: BusinessTestUnderstanding;
    /** Present on current backend responses; optional for additive compatibility with earlier coherent contracts. */
    catalogConfigurationVersion?: number;
  };

export interface CoherentRobotPlanPreviewReceipt extends RobotPlanPreviewReceipt {
  analysis: RobotPlanPreviewAnalysis;
  robotPlanAssembly: AssembledRobotPlan;
}

export interface RobotPlanPreviewDiagnosticResponse {
  code: 'PREVIEW_NOT_ASSEMBLED';
  message: string;
  analysis: RobotPlanPreviewAnalysis;
  robotPlanAssembly: NotAssembledRobotPlan;
}

// Transport checks only: the backend remains the authority for business rules, permissions and V4.
type JsonObject = Record<string, unknown>;
function object(value: unknown): value is JsonObject {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}
function strings(value: unknown): value is string[] { return Array.isArray(value) && value.every(v => typeof v === 'string'); }
function nullableString(value: unknown): boolean { return value === null || typeof value === 'string'; }
function index(value: unknown): boolean { return Number.isInteger(value) && (value as number) >= 0; }
function assertion(value: unknown): boolean {
  return object(value) && (value.scope === 'STEP' || value.scope === 'GLOBAL') && index(value.index);
}
function capability(value: unknown): boolean {
  return object(value) && index(value.stepIndex) &&
    ['NAVIGATION', 'PAGE_TITLE_VERIFICATION', 'SHELL_VERIFICATION', 'UNSUPPORTED'].includes(value.type as string) &&
    nullableString(value.target) && strings(value.arguments);
}
export function isRobotPlanPreviewAnalysis(value: unknown): value is RobotPlanPreviewAnalysis {
  if (!object(value) || !object(value.understanding)) return false;
  const u = value.understanding;
  return nullableString(u.intent) && ['preconditions', 'testData', 'assertions', 'ambiguities',
    'clarificationQuestions', 'assumptions', 'missingInformation'].every(key => strings(u[key])) &&
    Array.isArray(u.steps) && u.steps.every(step => object(step) && nullableString(step.action) &&
      strings(step.data) && nullableString(step.assertion)) &&
    ['understandingStatus', 'mappingStatus', 'mappingDiagnosticStatus'].every(key => typeof value[key] === 'string') &&
    typeof value.generationAllowed === 'boolean' && strings(value.clarificationQuestions) && strings(value.mappingRuleIds) &&
    Array.isArray(value.issues) && value.issues.every(issue => object(issue) && typeof issue.code === 'string' &&
      nullableString(issue.field) && typeof issue.message === 'string' && typeof issue.blocking === 'boolean') &&
    Array.isArray(value.mappingDiagnostics) && value.mappingDiagnostics.every(d => object(d) && index(d.stepIndex) &&
      ['MAPPED', 'CAPABILITY_MISSING', 'AMBIGUOUS', 'ARGUMENT_INVALID', 'NOT_EVALUATED'].includes(d.status as string) &&
      (d.capability === null || capability(d.capability)) && nullableString(d.keywordName) &&
      nullableString(d.ruleId) && nullableString(d.message));
}
function assemblyContext(value: unknown): value is JsonObject {
  return object(value) && nullableString(value.projectId) && index(value.catalogConfigurationVersion) &&
    typeof value.registryVersion === 'string' && typeof value.mappingRulesetVersion === 'string';
}
function isRobotPlanStepTrace(value: unknown, humanCatalog = false): value is import('./robot-specification.models').RobotPlanStepTrace {
  return object(value) && index(value.businessStepIndex) && index(value.robotStepIndex) &&
    (humanCatalog ? value.capabilityType === null && typeof value.ruleId === 'string' && /^HUMAN_V4:[0-9a-f-]{36}$/.test(value.ruleId) : ['NAVIGATION', 'PAGE_TITLE_VERIFICATION', 'SHELL_VERIFICATION'].includes(value.capabilityType as string)) &&
    typeof value.keywordName === 'string' && typeof value.ruleId === 'string' &&
    Array.isArray(value.assertionReferences) && value.assertionReferences.every(assertion);
}
export function isAssembled(value: unknown): value is AssembledRobotPlan {
  if (!assemblyContext(value) || value.status !== 'ASSEMBLED' || typeof value.projectId !== 'string' ||
      !object(value.plan) || typeof value.plan.schemaVersion !== 'string' || typeof value.plan.name !== 'string' ||
      !Array.isArray(value.plan.steps) || value.plan.steps.length === 0 ||
      !value.plan.steps.every(step => object(step) && typeof step.keyword === 'string' && strings(step.arguments)) ||
      !Array.isArray(value.traces) || !value.traces.every(trace => isRobotPlanStepTrace(trace, value.registryVersion === 'V4_CATALOG_SELECTION_1' && value.mappingRulesetVersion === 'HUMAN_VALIDATED_CATALOG_1')) ||
      !Array.isArray(value.diagnostics) || value.diagnostics.length !== 0 ||
      !Number.isInteger(value.catalogConfigurationVersion) || (value.catalogConfigurationVersion as number) < 1 ||
      typeof value.registryVersion !== 'string' || !value.registryVersion.trim() ||
      typeof value.mappingRulesetVersion !== 'string' || !value.mappingRulesetVersion.trim()) return false;

  return true;
}

function isAssemblyCoherentWithAnalysis(assembly: AssembledRobotPlan, analysis: RobotPlanPreviewAnalysis): boolean {
  if ((analysis.catalogConfigurationVersion !== undefined &&
        analysis.catalogConfigurationVersion !== assembly.catalogConfigurationVersion) ||
      analysis.understandingStatus !== 'COMPLETE' || analysis.mappingStatus !== 'MAPPED' ||
      analysis.mappingDiagnosticStatus !== 'MAPPED' || !analysis.generationAllowed ||
      analysis.issues.some(issue => issue.blocking)) return false;

  const businessSteps = analysis.understanding.steps;
  const robotSteps = assembly.plan.steps;
  const traces = assembly.traces;
  const mappingDiagnostics = analysis.mappingDiagnostics;
  if (businessSteps.length === 0 || traces.length !== businessSteps.length ||
      mappingDiagnostics.length !== businessSteps.length) return false;

  const seenBusinessSteps = new Set<number>();
  const referencedRobotSteps = new Set<number>();
  const seenMappingDiagnostics = new Set<number>();
  for (const diagnostic of mappingDiagnostics) {
    if (diagnostic.status !== 'MAPPED' || diagnostic.stepIndex >= businessSteps.length ||
        seenMappingDiagnostics.has(diagnostic.stepIndex) || !diagnostic.keywordName || !diagnostic.ruleId ||
        !diagnostic.capability || diagnostic.capability.type === 'UNSUPPORTED') return false;
    seenMappingDiagnostics.add(diagnostic.stepIndex);
  }

  for (const trace of traces) {
    if (trace.businessStepIndex >= businessSteps.length ||
        seenBusinessSteps.has(trace.businessStepIndex) || !index(trace.robotStepIndex) ||
        trace.robotStepIndex >= robotSteps.length || !trace.ruleId.trim()) return false;

    const instruction = robotSteps[trace.robotStepIndex];
    if (instruction.keyword !== trace.keywordName) return false;
    const diagnostic = mappingDiagnostics.find(value => value.stepIndex === trace.businessStepIndex);
    if (!diagnostic || diagnostic.keywordName !== trace.keywordName || diagnostic.ruleId !== trace.ruleId ||
        diagnostic.capability?.type !== trace.capabilityType) return false;

    for (const reference of trace.assertionReferences) {
      if (reference.scope === 'STEP') {
        if (reference.index !== trace.businessStepIndex || reference.index >= businessSteps.length ||
            !businessSteps[reference.index].assertion?.trim()) return false;
      } else if (reference.index >= analysis.understanding.assertions.length ||
          !analysis.understanding.assertions[reference.index]?.trim()) return false;
    }
    seenBusinessSteps.add(trace.businessStepIndex);
    referencedRobotSteps.add(trace.robotStepIndex);
  }

  // Every business step and every emitted Robot instruction must have a trace.
  return seenBusinessSteps.size === businessSteps.length &&
    robotSteps.every((_step, index) => referencedRobotSteps.has(index));
}
export function isCoherentRobotPlanPreviewReceipt(value: unknown, projectId: string): value is CoherentRobotPlanPreviewReceipt {
  if (!object(value) || typeof value.previewId !== 'string' || value.previewId.length === 0 ||
      typeof value.expiresAt !== 'string' || !Number.isFinite(Date.parse(value.expiresAt)) ||
      !isRobotPlanPreviewAnalysis(value.analysis) || !value.analysis.generationAllowed ||
      !isAssembled(value.robotPlanAssembly)) return false;
  return value.robotPlanAssembly.projectId === projectId &&
    isAssemblyCoherentWithAnalysis(value.robotPlanAssembly, value.analysis);
}
export function isRobotPlanPreviewDiagnosticResponse(value: unknown): value is RobotPlanPreviewDiagnosticResponse {
  if (!object(value) || value.code !== 'PREVIEW_NOT_ASSEMBLED' || typeof value.message !== 'string' ||
      'previewId' in value || 'expiresAt' in value || !isRobotPlanPreviewAnalysis(value.analysis) || value.analysis.generationAllowed) return false;
  const a = value.robotPlanAssembly;
  return assemblyContext(a) && a.status === 'NOT_ASSEMBLED' && a.plan === null &&
    Array.isArray(a.traces) && a.traces.length === 0 && Array.isArray(a.diagnostics) &&
    a.diagnostics.every(d => object(d) && typeof d.code === 'string' && typeof d.message === 'string' &&
      (d.businessStepIndex === null || index(d.businessStepIndex)) && (d.assertionReference === null || assertion(d.assertionReference)));
}

export interface CreateDraftFromPreviewRequest {
  previewId: string;
  businessName: string;
  businessDescription: string;
}

export interface DraftFromPreviewReceipt {
  /** UI navigation hint only; confers no authorization. */
  finalization?: boolean;
  scenarioId: string;
  versionId: string;
  versionNumber: number;
  publicationStatus: PersistedScenarioPublicationStatus;
}

/** Exact evidence returned inside Review, not a client-side certification. */
export interface PreviewEvidence {
  schemaVersion: number;
  id: string;
  projectId: string;
  actor: WorkflowActorIdentity;
  createdAt: string;
  expiresAt: string;
  businessRequest: string;
  understanding: BusinessTestUnderstanding;
  validation: BusinessUnderstandingValidationResult;
  assembly: RobotPlanAssemblyResult;
  catalogHash: string;
  certificationHash: string;
}

/** Authenticated by the backend; the browser checks transport coherence only. */
export interface DeterministicDesignEvidence {
  schemaVersion: 1 | 2 | 3;
  id: string;
  projectId: string;
  actor: WorkflowActorIdentity;
  generationMode: 'DETERMINISTIC';
  createdAt: string;
  expiresAt: string;
  scenarioName: string;
  businessDescription: string | null;
  structuredSteps: { capability: string; parameters: Record<string, string> }[];
  catalogConfigurationVersion: number;
  catalogHash: string;
  certificationManifestHash: string | null;
  certificationAttestationHash: string | null;
  certificationVerifiedAt: string | null;
  certificationExpiresAt: string | null;
  registryVersion: string;
  mappingRulesetVersion: string;
  integrityKeyId: string;
  mapping: Record<string, unknown>;
  assembly: RobotPlanAssemblyResult;
  logicalCatalog?: { projectId: string; configurationVersion: number; profile: Record<string, unknown>;
    resources: Record<string, unknown>[]; keywords: Record<string, unknown>[] };
}

export interface ScenarioBusinessReview {
  projectId: string;
  scenarioId: string;
  versionId: string;
  businessName: string;
  businessDescription: string;
  plan: RobotPlan;
  provenance?: PreviewEvidence;
  generationMode?: 'DETERMINISTIC';
  deterministicProvenance?: DeterministicDesignEvidence;
  contentHash: string;
}

export interface BusinessValidationRequest { expectedContentHash: string; idempotencyKey: string; }
export interface BusinessValidationReceipt {
  id: string;
  projectId: string;
  scenarioId: string;
  versionId: string;
  contentHash: string;
  actor: WorkflowActorIdentity;
  idempotencyKey: string;
  requestHash: string;
  validatedAt: string;
}

export interface SourcePreparationRequest { validationId: string; expectedContentHash: string; }
export interface SourcePreparationReceipt {
  projectId: string;
  scenarioId: string;
  versionId: string;
  validationId: string;
  contentHash: string;
  actor: WorkflowActorIdentity;
  requestHash: string;
  sourceSha256: string;
  sourceBytes: number;
  generatorVersion: string;
  certificationHash: string;
  preparedAt: string;
}

/** Persisted audits, never current certification or publication eligibility. */
export interface ScenarioPreparationAudits {
  projectId: string;
  scenarioId: string;
  versionId: string;
  businessValidations: BusinessValidationReceipt[];
  sourcePreparation: SourcePreparationReceipt | null;
}

export type PublicationOperationState = 'RESERVED' | 'ARTIFACT_READY' | 'PUBLISHED';
export interface PublicationReservation {
  id: string;
  projectId: string;
  scenarioId: string;
  versionId: string;
  actor: WorkflowActorIdentity;
  requestHash: string;
  contentHash: string;
  preparationHash: string;
  sourceSha256: string;
  sourceBytes: number;
  fileName: string;
  reservedAt: string;
}

export interface PublicationOperation {
  reservation: PublicationReservation;
  state: PublicationOperationState;
  publishedAt: string | null;
}
