import { Injectable, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { EMPTY, Observable, Subject, catchError, defer, mergeMap, takeUntil, tap } from 'rxjs';
import { DeletionKey, DeletionOptions, DeletionService } from './deletion.service';

interface CheckJob {
  key: DeletionKey;
  cancelled: boolean;
  stop: Subject<void>;
  next: (value: DeletionOptions) => void;
  error: (error: unknown) => void;
  complete: () => void;
}

/** One application-wide queue: no request from templates, at most four active checks. */
@Injectable({ providedIn: 'root' })
export class DeletionCheckQueue {
  private readonly api = inject(DeletionService);
  private readonly jobs = new Subject<CheckJob>();
  constructor() {
    this.jobs.pipe(mergeMap(job => defer(() => job.cancelled ? EMPTY : this.api.eligibility(job.key).pipe(
      takeUntil(job.stop), tap({ next: value => job.next(value), complete: () => job.complete() })
    )).pipe(catchError(error => { job.error(error); return EMPTY; })), 4), takeUntilDestroyed()).subscribe();
  }
  check(key: DeletionKey): Observable<DeletionOptions> {
    return new Observable(observer => {
      const job: CheckJob = { key: { ...key }, cancelled: false, stop: new Subject<void>(),
        next: value => observer.next(value), error: error => observer.error(error), complete: () => observer.complete() };
      this.jobs.next(job);
      return () => { job.cancelled = true; job.stop.next(); job.stop.complete(); };
    });
  }
}
