import { HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { MonoTypeOperatorFunction, catchError, from, mergeMap, throwError } from 'rxjs';
import { RobotPlanPreviewDiagnosticResponse, isRobotPlanPreviewDiagnosticResponse } from '../models/robot-scenario-workflow.models';

/** Explicit transport option for the existing local admin filter, not an identity or permission. */
export interface LocalWorkflowRequestOptions { adminToken?: string; }

// No storage lookup, interceptor or default credential. D1 has no UI caller.
export function localWorkflowHeaders(options?: LocalWorkflowRequestOptions): { headers?: HttpHeaders } {
  return options?.adminToken
    ? { headers: new HttpHeaders({ 'X-EduPilot-Admin-Token': options.adminToken }) }
    : {};
}

export function workflowProjectUrl(projectId: string): string {
  return `/api/test-projects/${encodeURIComponent(projectId)}`;
}

export function workflowScenarioUrl(projectId: string, scenarioId: string): string {
  return `${workflowProjectUrl(projectId)}/scenarios/${encodeURIComponent(scenarioId)}`;
}

export function workflowVersionUrl(projectId: string, scenarioId: string, versionId: string): string {
  return `${workflowScenarioUrl(projectId, scenarioId)}/versions/${encodeURIComponent(versionId)}`;
}

export class RobotWorkflowHttpError extends Error {
  constructor(
    public readonly status: number,
    public readonly code: string,
    message: string,
    public readonly catalogEligibilityStatus?: string | null
  ) {
    super(message);
    this.name = 'RobotWorkflowHttpError';
  }
}

export class RobotPlanPreviewDiagnosticError extends RobotWorkflowHttpError {
  readonly analysis: RobotPlanPreviewDiagnosticResponse['analysis'];
  readonly robotPlanAssembly: RobotPlanPreviewDiagnosticResponse['robotPlanAssembly'];

  constructor(body: RobotPlanPreviewDiagnosticResponse, eligibility?: string | null) {
    super(409, body.code, body.message, eligibility);
    this.name = 'RobotPlanPreviewDiagnosticError';
    this.analysis = body.analysis;
    this.robotPlanAssembly = body.robotPlanAssembly;
  }
}

async function errorBody(value: unknown): Promise<Record<string, unknown> | undefined> {
  try {
    if (typeof Blob !== 'undefined' && value instanceof Blob) value = await value.text();
    if (typeof value === 'string') value = JSON.parse(value) as unknown;
    return value !== null && typeof value === 'object' && !Array.isArray(value)
      ? value as Record<string, unknown> : undefined;
  } catch {
    return undefined;
  }
}

/** Preserve server fields, including JSON received as a Blob for report requests. No status guessing. */
export function workflowHttpErrors<T>(): MonoTypeOperatorFunction<T> {
  return catchError((error: unknown) => from(toWorkflowError(error)).pipe(
    mergeMap(mapped => throwError(() => mapped))
  ));
}

async function toWorkflowError(error: unknown): Promise<RobotWorkflowHttpError> {
  if (error instanceof RobotWorkflowHttpError) return error;
  const status = error instanceof HttpErrorResponse ? error.status : 0;
  const body = await errorBody(error instanceof HttpErrorResponse ? error.error : undefined);
  const eligibility = body?.catalogEligibilityStatus;
  const catalogStatus = eligibility === null ? null : typeof eligibility === 'string' ? eligibility : undefined;
  if (status === 409 && isRobotPlanPreviewDiagnosticResponse(body))
    return new RobotPlanPreviewDiagnosticError(body, catalogStatus);
  return new RobotWorkflowHttpError(
    status,
    typeof body?.code === 'string' ? body.code : status === 0 ? 'REQUEST_FAILED' : 'HTTP_ERROR',
    typeof body?.message === 'string' ? body.message : 'La requête a échoué.',
    catalogStatus
  );
}
