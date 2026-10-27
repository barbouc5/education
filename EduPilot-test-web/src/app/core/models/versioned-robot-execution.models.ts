import {
  ExecutionHistoryPage, PersistedExecutionReport, PersistedRobotExecution
} from './robot-execution-history.models';

// Extend the persisted projection, never the legacy Runner response (id + suite).
export interface VersionedRobotExecution extends PersistedRobotExecution {
  createdAt: string;
  updatedAt: string;
  replayedFromExecutionId: string | null;
}

export interface VersionedExecutionHistoryPage extends ExecutionHistoryPage {
  content: VersionedRobotExecution[];
}

export interface VersionedExecutionReport extends PersistedExecutionReport {
  reportType: 'REPORT_HTML' | 'LOG_HTML' | 'OUTPUT_XML' | 'SCREENSHOT';
}

export interface StartVersionedExecutionRequest { environmentId: string; idempotencyKey: string; }
export interface ReplayVersionedExecutionRequest { idempotencyKey: string; }
