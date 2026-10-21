export type RobotExecutionStatus =
  | 'QUEUED'
  | 'RUNNING'
  | 'PASSED'
  | 'FAILED'
  | 'ERROR'
  | 'TIMED_OUT';

export type RobotReportType = 'report.html' | 'log.html' | 'output.xml';

export interface RobotExecutionRequest {
  suite: string;
  projectId?: string;
  environmentId?: string;
}

export interface RobotExecutionResponse {
  id: string;
  suite: string;
  status: RobotExecutionStatus;
  queuedAt: string;
  startedAt: string | null;
  finishedAt: string | null;
  exitCode: number | null;
  message: string;
}

export interface RobotExecutionApiError {
  code: string;
  message: string;
}

export type RobotExecutionErrorKind =
  | 'invalid-request'
  | 'not-found'
  | 'runner-unavailable'
  | 'timeout'
  | 'network'
  | 'unexpected';

export const TERMINAL_ROBOT_STATUSES: ReadonlySet<RobotExecutionStatus> = new Set([
  'PASSED',
  'FAILED',
  'ERROR',
  'TIMED_OUT'
]);

export const ROBOT_STATUS_LABELS: Readonly<Record<RobotExecutionStatus, string>> = {
  QUEUED: 'En attente',
  RUNNING: 'Test en cours',
  PASSED: 'Test réussi',
  FAILED: 'Test échoué',
  ERROR: 'Erreur technique',
  TIMED_OUT: 'Délai dépassé'
};

export function isValidPublishedSuiteName(fileName: string | null | undefined): boolean {
  return typeof fileName === 'string' &&
    /^[a-z0-9](?:[a-z0-9-]{0,78}[a-z0-9])?\.robot$/.test(fileName);
}

export function canStartRobotExecution(
  published: boolean,
  fileName: string | null | undefined,
  starting: boolean,
  polling: boolean
): boolean {
  return published && isValidPublishedSuiteName(fileName) && !starting && !polling;
}
