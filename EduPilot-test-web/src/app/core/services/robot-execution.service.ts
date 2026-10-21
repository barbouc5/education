import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable, catchError, throwError } from 'rxjs';

import {
  RobotExecutionApiError,
  RobotExecutionErrorKind,
  RobotExecutionRequest,
  RobotExecutionResponse,
  RobotReportType
} from '../models/robot-execution.models';

export class RobotExecutionServiceError extends Error {
  constructor(
    public readonly kind: RobotExecutionErrorKind,
    message: string,
    public readonly status?: number,
    public readonly apiCode?: string
  ) {
    super(message);
    this.name = 'RobotExecutionServiceError';
  }
}

@Injectable({ providedIn: 'root' })
export class RobotExecutionService {
  private readonly endpoint = '/api/robot-executions';

  constructor(private readonly http: HttpClient) {}

  startExecution(suite: string, projectId?: string, environmentId?: string): Observable<RobotExecutionResponse> {
    const request: RobotExecutionRequest = { suite, projectId, environmentId };
    return this.http.post<RobotExecutionResponse>(this.endpoint, request).pipe(
      catchError((error: unknown) => throwError(() => this.mapError(error)))
    );
  }

  getExecution(id: string): Observable<RobotExecutionResponse> {
    return this.http.get<RobotExecutionResponse>(`${this.endpoint}/${encodeURIComponent(id)}`).pipe(
      catchError((error: unknown) => throwError(() => this.mapError(error)))
    );
  }

  getReport(id: string, reportType: RobotReportType): Observable<Blob> {
    return this.http.get(
      `${this.endpoint}/${encodeURIComponent(id)}/reports/${reportType}`,
      { responseType: 'blob' }
    ).pipe(
      catchError((error: unknown) => throwError(() => this.mapError(error)))
    );
  }

  reportUrl(id: string, reportType: RobotReportType): string {
    return `${this.endpoint}/${encodeURIComponent(id)}/reports/${reportType}`;
  }

  private mapError(error: unknown): RobotExecutionServiceError {
    if (!(error instanceof HttpErrorResponse)) {
      return new RobotExecutionServiceError(
        'unexpected',
        'Une erreur inattendue empêche le suivi du test.'
      );
    }
    if (error.status === 0) {
      return new RobotExecutionServiceError(
        'network',
        'EduPilot-ai est injoignable. Vérifiez la connexion puis réessayez.',
        error.status
      );
    }

    const apiError = this.readApiError(error.error);
    const details = { status: error.status, apiCode: apiError?.code };
    switch (error.status) {
      case 400:
        return new RobotExecutionServiceError(
          'invalid-request', 'Le scénario publié ne peut pas être exécuté.', details.status, details.apiCode
        );
      case 404:
        return new RobotExecutionServiceError(
          'not-found', 'L’exécution ou le rapport demandé est introuvable.', details.status, details.apiCode
        );
      case 502:
        return new RobotExecutionServiceError(
          'runner-unavailable', 'Le service d’exécution est temporairement indisponible.', details.status, details.apiCode
        );
      case 504:
        return new RobotExecutionServiceError(
          'timeout', 'Le service d’exécution ne répond pas dans le délai prévu.', details.status, details.apiCode
        );
      default:
        return new RobotExecutionServiceError(
          'unexpected', 'Le test ne peut pas être suivi pour le moment.', details.status, details.apiCode
        );
    }
  }

  private readApiError(value: unknown): RobotExecutionApiError | undefined {
    if (
      typeof value === 'object' && value !== null &&
      'code' in value && typeof value.code === 'string' &&
      'message' in value && typeof value.message === 'string'
    ) {
      return { code: value.code, message: value.message };
    }
    return undefined;
  }
}
