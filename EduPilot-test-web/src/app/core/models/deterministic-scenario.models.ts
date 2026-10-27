import { AssembledRobotPlan } from './robot-specification.models';

/** Project-scoped capability metadata returned by deterministic-capabilities. */
export interface DeterministicCapabilitiesResponse {
  projectId: string;
  catalogConfigurationVersion: number;
  registryVersion: string;
  capabilities: DeterministicCapability[];
}

export interface DeterministicCapability {
  id: string;
  label: string;
  description: string;
  parameters: DeterministicCapabilityParameter[];
}

export interface DeterministicCapabilityParameter {
  id: string;
  label: string;
  type: string;
  required: boolean;
  maxLength: number;
  allowedValues: string[];
}

export interface DeterministicScenarioStepInput {
  capability: string;
  parameters: Record<string, string>;
}

export interface CreateDeterministicPreviewRequest {
  name: string;
  businessDescription?: string;
  steps: DeterministicScenarioStepInput[];
}

export interface DeterministicPreviewReceipt {
  previewId: string;
  expiresAt: string;
  projectId: string;
  generationMode: 'DETERMINISTIC';
  validation: { status: string; diagnostics: string[] };
  assembly: AssembledRobotPlan;
  diagnostics: { code: string; businessStepIndex: number | null; message: string }[];
}

export interface CreateDeterministicDraftRequest {
  previewId: string;
  businessName: string;
  businessDescription: string;
}
