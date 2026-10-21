export interface GenerateRobotScenarioRequest {
  scenario: string;
}

export interface RobotStep {
  keyword: string;
  arguments: string[];
}

export interface RobotPlan {
  schemaVersion: string;
  name: string;
  steps: RobotStep[];
}

export interface GenerateRobotScenarioResponse {
  schemaVersion: string;
  plan: RobotPlan;
  fileName: string;
  robotSource: string;
  published: boolean;
}

export interface RobotScenarioApiError {
  code: string;
  message: string;
}

export type RobotScenarioErrorKind =
  | 'invalid-request'
  | 'rejected-plan'
  | 'ai-unavailable'
  | 'network'
  | 'unexpected';
