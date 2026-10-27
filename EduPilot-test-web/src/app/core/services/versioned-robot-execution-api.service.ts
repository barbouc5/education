import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';

import { ExecutionHistoryFilters, RobotExecutionComparison } from '../models/robot-execution-history.models';
import { RobotReportType } from '../models/robot-execution.models';
import {
  ReplayVersionedExecutionRequest, StartVersionedExecutionRequest, VersionedExecutionHistoryPage,
  VersionedExecutionReport, VersionedRobotExecution
} from '../models/versioned-robot-execution.models';
import {
  LocalWorkflowRequestOptions, localWorkflowHeaders, workflowHttpErrors, workflowProjectUrl,
  workflowScenarioUrl, workflowVersionUrl
} from './robot-workflow-http';

/** All calls go to EduPilot-ai. Admission and Runner/HMAC/bundle details stay on the server. */
@Injectable({ providedIn: 'root' })
export class VersionedRobotExecutionApiService {
  constructor(private readonly http: HttpClient) {}

  start(projectId: string, scenarioId: string, versionId: string, request: StartVersionedExecutionRequest,
        options?: LocalWorkflowRequestOptions): Observable<VersionedRobotExecution> {
    return this.http.post<VersionedRobotExecution>(`${workflowVersionUrl(projectId, scenarioId, versionId)}/executions`, {
      environmentId: request.environmentId, idempotencyKey: request.idempotencyKey
    }, localWorkflowHeaders(options)).pipe(workflowHttpErrors());
  }

  replay(projectId: string, executionId: string, request: ReplayVersionedExecutionRequest,
         options?: LocalWorkflowRequestOptions): Observable<VersionedRobotExecution> {
    return this.http.post<VersionedRobotExecution>(`${this.executionUrl(projectId, executionId)}/replay`,
      { idempotencyKey: request.idempotencyKey }, localWorkflowHeaders(options)).pipe(workflowHttpErrors());
  }

  get(projectId: string, executionId: string): Observable<VersionedRobotExecution> {
    // A persisted read only; never substituted for the explicit refresh command.
    return this.http.get<VersionedRobotExecution>(this.executionUrl(projectId, executionId)).pipe(workflowHttpErrors());
  }

  refresh(projectId: string, executionId: string,
          options?: LocalWorkflowRequestOptions): Observable<VersionedRobotExecution> {
    return this.http.post<VersionedRobotExecution>(`${this.executionUrl(projectId, executionId)}/refresh`,
      null, localWorkflowHeaders(options)).pipe(workflowHttpErrors());
  }

  history(projectId: string, filters: ExecutionHistoryFilters = {}): Observable<VersionedExecutionHistoryPage> {
    let params = new HttpParams();
    // Do not forward arbitrary properties from wider runtime objects.
    const keys: (keyof ExecutionHistoryFilters)[] = [
      'scenarioId', 'versionId', 'environmentId', 'status', 'from', 'to', 'page', 'size', 'sort'
    ];
    for (const key of keys) {
      const value = filters[key];
      if (value !== undefined && value !== null && value !== '') params = params.set(key, String(value));
    }
    return this.http.get<VersionedExecutionHistoryPage>(`${workflowProjectUrl(projectId)}/robot-executions`, { params })
      .pipe(workflowHttpErrors());
  }

  listForScenario(projectId: string, scenarioId: string): Observable<VersionedRobotExecution[]> {
    return this.http.get<VersionedRobotExecution[]>(`${workflowScenarioUrl(projectId, scenarioId)}/executions`)
      .pipe(workflowHttpErrors());
  }

  reports(projectId: string, executionId: string): Observable<VersionedExecutionReport[]> {
    return this.http.get<VersionedExecutionReport[]>(`${this.executionUrl(projectId, executionId)}/reports`)
      .pipe(workflowHttpErrors());
  }

  getReport(projectId: string, executionId: string, type: RobotReportType): Observable<Blob> {
    return this.http.get(`${this.executionUrl(projectId, executionId)}/reports/${encodeURIComponent(type)}`,
      { responseType: 'blob' }).pipe(workflowHttpErrors());
  }

  compare(projectId: string, left: string, right: string): Observable<RobotExecutionComparison> {
    const params = new HttpParams().set('left', left).set('right', right);
    return this.http.get<RobotExecutionComparison>(`${workflowProjectUrl(projectId)}/robot-executions/compare`, { params })
      .pipe(workflowHttpErrors());
  }

  private executionUrl(projectId: string, executionId: string): string {
    return `${workflowProjectUrl(projectId)}/robot-executions/${encodeURIComponent(executionId)}`;
  }
}
