import { Injectable, InjectionToken, inject } from '@angular/core';
import { EMPTY, Observable, exhaustMap, map, take, takeWhile, timer } from 'rxjs';
import { VersionedRobotExecution } from '../../core/models/versioned-robot-execution.models';
import { TestProjectService } from '../../core/services/test-project.service';
import { VersionedRobotExecutionApiService } from '../../core/services/versioned-robot-execution-api.service';
import { RobotWorkflowHttpError } from '../../core/services/robot-workflow-http';

export const EXECUTION_REFRESH_TICKS = new InjectionToken<Observable<number>>('Execution refresh ticks', {
  providedIn: 'root', factory: () => timer(2000, 2000)
});

export function executionIsActive(execution: VersionedRobotExecution): boolean {
  return ['STARTING', 'QUEUED', 'RUNNING'].includes(execution.status);
}

/** Synchronizes an existing execution only. Never starts or replays a Robot test. */
@Injectable({ providedIn: 'root' })
export class ExecutionTrackingService {
  private readonly api = inject(VersionedRobotExecutionApiService);
  private readonly projects = inject(TestProjectService);
  private readonly ticks = inject(EXECUTION_REFRESH_TICKS);

  watch(execution: VersionedRobotExecution): Observable<VersionedRobotExecution> {
    if (!executionIsActive(execution)) return EMPTY;
    return this.ticks.pipe(
      // Five minutes at the default interval. No overlapping requests or automatic error retries.
      take(150),
      exhaustMap(() => this.api.refresh(execution.projectId, execution.id)),
      map(value => {
        if (value.id !== execution.id || value.projectId !== execution.projectId
            || value.scenarioVersionId !== execution.scenarioVersionId || value.environmentId !== execution.environmentId)
          throw new RobotWorkflowHttpError(409, 'EXECUTION_REFRESH_CONTEXT_MISMATCH', 'Reçu de suivi incohérent.');
        return value;
      }),
      takeWhile(executionIsActive, true)
    );
  }
}
