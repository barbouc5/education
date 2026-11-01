import { Injectable } from '@angular/core';
import { ExecutionHistoryFilters } from '../../core/models/robot-execution-history.models';

export interface ExecutionHistoryState {
  projectId: string;
  projectFilterActive: boolean;
  filters: ExecutionHistoryFilters;
}

/** Navigation-session state only; never stores results, proofs, credentials or access decisions. */
@Injectable({ providedIn: 'root' })
export class ExecutionHistoryStateService {
  private state?: ExecutionHistoryState;

  restore(projectId: string): ExecutionHistoryState | undefined {
    return this.state?.projectId === projectId ? { ...this.state, filters: { ...this.state.filters } } : undefined;
  }

  remember(state: ExecutionHistoryState): void {
    this.state = { ...state, filters: { ...state.filters } };
  }
}
