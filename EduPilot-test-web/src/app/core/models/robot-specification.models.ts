import { RobotPlan } from './robot-scenario.models';

// Mirrors robot/specification Java records. These are analysis results, not authorizations.
export interface BusinessTestStep {
  action: string | null;
  data: string[];
  assertion: string | null;
  keywordCandidate: string | null;
}

export interface BusinessTestSpecification {
  intent: string | null;
  preconditions: string[];
  steps: BusinessTestStep[];
  testData: string[];
  assertions: string[];
  ambiguities: string[];
  assumptions: string[];
  keywordCandidates: string[];
}

export interface BusinessTestUnderstanding {
  intent: string | null;
  preconditions: string[];
  steps: { action: string | null; data: string[]; assertion: string | null }[];
  testData: string[];
  assertions: string[];
  ambiguities: string[];
  clarificationQuestions: string[];
  assumptions: string[];
  missingInformation: string[];
}

export interface TestSpecificationIssue {
  code: string;
  field: string | null;
  message: string;
  blocking: boolean;
}

export interface BusinessUnderstandingValidationResult {
  status: string;
  issues: TestSpecificationIssue[];
  clarificationQuestions: string[];
}

export type BusinessCapabilityType = 'NAVIGATION' | 'PAGE_TITLE_VERIFICATION' | 'SHELL_VERIFICATION' | 'UNSUPPORTED';
export interface BusinessCapabilityRequest {
  stepIndex: number;
  type: BusinessCapabilityType;
  target: string | null;
  arguments: string[];
}

export interface BusinessAssertionReference { scope: 'STEP' | 'GLOBAL'; index: number; }
export interface RobotStepMappingDiagnostic {
  stepIndex: number;
  status: 'MAPPED' | 'CAPABILITY_MISSING' | 'AMBIGUOUS' | 'ARGUMENT_INVALID' | 'NOT_EVALUATED';
  capability: BusinessCapabilityRequest | null;
  keywordName: string | null;
  ruleId: string | null;
  message: string | null;
}

export interface RobotPlanAssemblyIssue {
  code: string;
  businessStepIndex: number | null;
  assertionReference: BusinessAssertionReference | null;
  message: string;
}

export interface RobotPlanStepTrace {
  businessStepIndex: number;
  robotStepIndex: number;
  capabilityType: BusinessCapabilityType | null;
  keywordName: string;
  ruleId: string;
  assertionReferences: BusinessAssertionReference[];
}

interface AssemblyContext {
  projectId: string | null;
  catalogConfigurationVersion: number;
  registryVersion: string;
  mappingRulesetVersion: string;
}

export type AssembledRobotPlan = AssemblyContext & {
  status: 'ASSEMBLED';
  projectId: string;
  plan: RobotPlan;
  traces: RobotPlanStepTrace[];
  diagnostics: [];
};

export type NotAssembledRobotPlan = AssemblyContext & {
  status: 'NOT_ASSEMBLED';
  plan: null;
  traces: [];
  diagnostics: RobotPlanAssemblyIssue[];
};

/** NOT_ASSEMBLED never carries a partial plan or executable traces. */
export type RobotPlanAssemblyResult = AssembledRobotPlan | NotAssembledRobotPlan;

export interface TestSpecificationArgument {
  name: string;
  type: string;
  required: boolean;
  maxLength: number;
  allowedValues: string[];
}

export interface TestSpecificationResponse {
  projectId: string;
  catalogConfigurationVersion: number;
  specification: BusinessTestSpecification | null;
  keywordCandidates: { name: string; arguments: TestSpecificationArgument[]; catalogConfigurationVersion: number }[];
  issues: TestSpecificationIssue[];
  /** Preview/DRAFT readiness only; never permission to publish or execute. */
  generationAllowed: boolean;
  understandingStatus: string;
  mappingStatus: string;
  clarificationQuestions: string[];
  mappingRuleIds: string[];
  ragEnabled: boolean;
  retrievedKnowledgeCount: number;
  retrievedKnowledgeIds: string[];
  retrievalDurationMs: number;
  mappingDiagnosticStatus: string;
  mappingDiagnostics: RobotStepMappingDiagnostic[];
  // Omitted by @JsonInclude(NON_NULL) on older analysis branches.
  robotPlanAssembly?: RobotPlanAssemblyResult | null;
}

export interface BusinessAnalysisRequest { businessRequest: string; }
