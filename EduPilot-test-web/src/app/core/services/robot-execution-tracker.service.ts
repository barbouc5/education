import { Injectable } from '@angular/core';
import { Observable, SchedulerLike, asyncScheduler, exhaustMap, takeUntil, takeWhile, timer } from 'rxjs';

import { RobotExecutionResponse, TERMINAL_ROBOT_STATUSES } from '../models/robot-execution.models';
import { RobotExecutionService } from './robot-execution.service';

@Injectable({ providedIn: 'root' })
export class RobotExecutionTracker {
  constructor(private readonly executionService: RobotExecutionService) {}

  track(
    id: string,
    stop$: Observable<unknown>,
    intervalMs = 2_000,
    scheduler: SchedulerLike = asyncScheduler
  ): Observable<RobotExecutionResponse> {
    return timer(intervalMs, intervalMs, scheduler).pipe(
      exhaustMap(() => this.executionService.getExecution(id)),
      takeWhile((execution) => !TERMINAL_ROBOT_STATUSES.has(execution.status), true),
      takeUntil(stop$)
    );
  }
}
