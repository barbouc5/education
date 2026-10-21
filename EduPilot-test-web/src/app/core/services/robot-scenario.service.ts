import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable, catchError, throwError } from 'rxjs';

import {
  GenerateRobotScenarioRequest,
  GenerateRobotScenarioResponse,
  RobotScenarioApiError,
  RobotScenarioErrorKind
} from '../models/robot-scenario.models';

export class RobotScenarioServiceError extends Error {
  constructor(
    public readonly kind: RobotScenarioErrorKind,
    message: string,
    public readonly status?: number,
    public readonly apiCode?: string
  ) {
    super(message);
    this.name = 'RobotScenarioServiceError';
  }
}

@Injectable({ providedIn: 'root' })
export class RobotScenarioService {
  private readonly endpoint = '/api/robot-scenarios/generate';

  constructor(private readonly http: HttpClient) {}

  generate(scenario: string, projectId?: string, environmentId?: string): Observable<GenerateRobotScenarioResponse> {
    const request: GenerateRobotScenarioRequest = { scenario, projectId, environmentId };
    return this.http.post<GenerateRobotScenarioResponse>(this.endpoint, request).pipe(
      catchError((error: unknown) => throwError(() => this.mapError(error)))
    );
  }

  private mapError(error: unknown): RobotScenarioServiceError {
    if (!(error instanceof HttpErrorResponse)) {
      return new RobotScenarioServiceError(
        'unexpected',
        'Une erreur inattendue empeche la generation du scenario.'
      );
    }

    if (error.status === 0) {
      return new RobotScenarioServiceError(
        'network',
        'Le service de generation est injoignable. Verifiez votre connexion puis reessayez.',
        error.status
      );
    }

    const apiError = this.readApiError(error.error);
    switch (error.status) {
      case 400:
        return new RobotScenarioServiceError(
          'invalid-request',
          apiError?.message ?? 'Le scenario saisi est invalide.',
          error.status,
          apiError?.code
        );
      case 422:
        return new RobotScenarioServiceError(
          'rejected-plan',
          apiError?.message ?? 'Le plan genere ne respecte pas les regles Robot autorisees.',
          error.status,
          apiError?.code
        );
      case 409:
        if (apiError?.code === 'PROJECT_ROBOT_CATALOG_UNAVAILABLE') {
          return new RobotScenarioServiceError(
            'catalog-unavailable',
            "Le catalogue Robot Framework de ce projet n'est pas actuellement activé. Contactez un administrateur pour vérifier et activer sa configuration.",
            error.status,
            apiError.code
          );
        }
        return new RobotScenarioServiceError(
          'invalid-request', apiError?.message ?? 'Le contexte du projet a changé.', error.status, apiError?.code
        );
      case 502:
        return new RobotScenarioServiceError(
          'ai-unavailable',
          apiError?.message ?? 'Le service IA est indisponible ou sa reponse est inexploitable.',
          error.status,
          apiError?.code
        );
      default:
        return new RobotScenarioServiceError(
          'unexpected',
          'La generation a echoue. Reessayez ulterieurement.',
          error.status,
          apiError?.code
        );
    }
  }

  private readApiError(value: unknown): RobotScenarioApiError | undefined {
    if (
      typeof value === 'object' &&
      value !== null &&
      'code' in value &&
      'message' in value &&
      typeof value.code === 'string' &&
      typeof value.message === 'string'
    ) {
      return { code: value.code, message: value.message };
    }
    return undefined;
  }
}
