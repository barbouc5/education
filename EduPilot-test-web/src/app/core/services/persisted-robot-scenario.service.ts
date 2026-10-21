import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable, catchError, throwError } from 'rxjs';
import { PersistedRobotScenario, PersistedRobotScenarioVersion, PersistedRobotScenarioVersionSummary, ScenarioDraft } from '../models/persisted-robot-scenario.models';

export class PersistedRobotScenarioError extends Error {
  constructor(public readonly status: number, public readonly code: string, message: string) { super(message); }
}

@Injectable({ providedIn: 'root' })
export class PersistedRobotScenarioService {
  constructor(private readonly http: HttpClient) {}
  list(projectId: string): Observable<PersistedRobotScenario[]> { return this.http.get<PersistedRobotScenario[]>(this.url(projectId)).pipe(this.handle()); }
  get(projectId: string, scenarioId: string): Observable<PersistedRobotScenario> { return this.http.get<PersistedRobotScenario>(`${this.url(projectId)}/${encodeURIComponent(scenarioId)}`).pipe(this.handle()); }
  versions(projectId: string, scenarioId: string): Observable<PersistedRobotScenarioVersionSummary[]> { return this.http.get<PersistedRobotScenarioVersionSummary[]>(`${this.url(projectId)}/${encodeURIComponent(scenarioId)}/versions`).pipe(this.handle()); }
  version(projectId: string, scenarioId: string, versionId: string): Observable<PersistedRobotScenarioVersion> { return this.http.get<PersistedRobotScenarioVersion>(`${this.url(projectId)}/${encodeURIComponent(scenarioId)}/versions/${encodeURIComponent(versionId)}`).pipe(this.handle()); }

  // Deliberately not called by the standard UI until business authentication exists.
  createDraft(projectId: string, scenarioId: string, draft: ScenarioDraft): Observable<PersistedRobotScenarioVersion> {
    return this.http.post<PersistedRobotScenarioVersion>(`${this.url(projectId)}/${encodeURIComponent(scenarioId)}/versions`, {
      baseVersionId: draft.baseVersionId, businessDescription: draft.businessDescription,
      planJson: JSON.stringify({ schemaVersion: '1.0', name: draft.name, steps: draft.steps })
    }).pipe(this.handle());
  }
  private url(projectId: string): string { return `/api/test-projects/${encodeURIComponent(projectId)}/scenarios`; }
  private handle<T>() { return (source: Observable<T>) => source.pipe(catchError((e: HttpErrorResponse) => {
    const body = e.error as { code?: string; message?: string } | null;
    return throwError(() => new PersistedRobotScenarioError(e.status, body?.code ?? 'SCENARIO_API_ERROR', body?.message ?? 'Service des scénarios indisponible.'));
  })); }
}
