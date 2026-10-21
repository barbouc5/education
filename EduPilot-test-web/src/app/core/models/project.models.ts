export interface TestProject {
  id: string;
  technicalKey: string;
  name: string;
  description: string | null;
  applicationType: string;
  active: boolean;
  robotConfigured: boolean;
  configurationVersion: number;
}

export interface TestEnvironment {
  id: string;
  projectId: string;
  code: string;
  name: string;
  browserBaseUrl: string;
  runnerBaseUrl: string;
  active: boolean;
}

export type ProjectPayload = Pick<TestProject,
  'technicalKey' | 'name' | 'description' | 'applicationType' | 'active' | 'configurationVersion'>;
export type EnvironmentPayload = Pick<TestEnvironment,
  'code' | 'name' | 'browserBaseUrl' | 'runnerBaseUrl' | 'active'>;
