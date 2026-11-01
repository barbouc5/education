/** Only engines whose complete lifecycle is implemented are offered at creation. */
export type TestEngine = 'ROBOT_FRAMEWORK';
export const DEFAULT_TEST_ENGINE: TestEngine = 'ROBOT_FRAMEWORK';
export interface AvailableTestEngine { code: string; label: string; }
/** Read-only fallback for existing projects, never a source of creation options. */
export function testEngineLabel(engine: string | undefined): string {
  return !engine || engine === DEFAULT_TEST_ENGINE ? 'Robot Framework' : engine;
}

export interface TestProject {
  id: string;
  technicalKey: string;
  name: string;
  description: string | null;
  applicationType: string;
  /** Optional while consuming an older API; persisted projects use the server value. */
  testEngine?: TestEngine;
  active: boolean;
  robotConfigured: boolean;
  configurationVersion: number;
  projectRevision: number;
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
  'technicalKey' | 'name' | 'description' | 'applicationType' | 'testEngine' | 'active' | 'projectRevision'>;
export type EnvironmentPayload = Pick<TestEnvironment,
  'code' | 'name' | 'browserBaseUrl' | 'runnerBaseUrl' | 'active'>;
