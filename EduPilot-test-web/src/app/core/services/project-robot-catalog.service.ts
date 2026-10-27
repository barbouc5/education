import { HttpClient, HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable, catchError, of, throwError } from 'rxjs';

import {
  CatalogApiError, CatalogMutationResponse, CatalogValidation, CatalogValidationMutationResponse,
  LocalCatalogPreparationResponse, ProjectRobotCatalog, RobotCatalogEligibility, RobotKeywordPayload, RobotResourceAdmin
} from '../models/robot-catalog.models';
import { TestProjectService } from './test-project.service';

export class RobotCatalogApiError extends Error {
  constructor(public readonly status: number, public readonly code: string,
              message: string, public readonly dependencies: string[] = [],
              public readonly field?: string, public readonly issues: unknown[] = []) {
    super(message);
  }
}

@Injectable({ providedIn: 'root' })
export class ProjectRobotCatalogService {
  constructor(private readonly http: HttpClient, private readonly projects: TestProjectService) {}

  getCatalog(projectId: string): Observable<ProjectRobotCatalog> {
    return this.http.get<ProjectRobotCatalog>(this.url(projectId)).pipe(this.handle());
  }
  getEligibility(projectId: string): Observable<RobotCatalogEligibility> {
    return this.eligibility(projectId, 'eligibility');
  }
  getDesignEligibility(projectId: string): Observable<RobotCatalogEligibility> {
    return this.eligibility(projectId, 'design-eligibility');
  }
  private eligibility(projectId: string, route: string): Observable<RobotCatalogEligibility> {
    return this.http.get<RobotCatalogEligibility>(`${this.url(projectId)}/${route}`).pipe(catchError((error: HttpErrorResponse) => {
      const body = error.error as Partial<RobotCatalogEligibility> & { code?: string } | null;
      if (error.status === 409 && body && body.projectId === projectId && body.eligible === false
          && typeof body.status === 'string' && typeof body.message === 'string') return of(body as RobotCatalogEligibility);
      return throwError(() => new RobotCatalogApiError(error.status, body?.code ?? 'CATALOG_API_ERROR',
        body?.message ?? 'Le service des catalogues Robot est indisponible.'));
    }));
  }
  getValidation(projectId: string): Observable<CatalogValidation> {
    return this.http.get<CatalogValidation>(`${this.url(projectId)}/validation`).pipe(this.handle());
  }
  getApprovedResources(projectId: string): Observable<RobotResourceAdmin[]> {
    return this.http.get<RobotResourceAdmin[]>(`${this.url(projectId)}/approved-resources`).pipe(this.handle());
  }
  associateResource(projectId: string, resourceId: string, importOrder: number,
                    version: number): Observable<CatalogMutationResponse> {
    return this.http.put<CatalogMutationResponse>(`${this.url(projectId)}/resources/${encodeURIComponent(resourceId)}`,
      { importOrder, expectedConfigurationVersion: version }, this.admin()).pipe(this.handle());
  }
  setResourceStatus(projectId: string, resourceId: string, active: boolean,
                    version: number): Observable<CatalogMutationResponse> {
    return this.http.patch<CatalogMutationResponse>(
      `${this.url(projectId)}/resources/${encodeURIComponent(resourceId)}/status`,
      { active, expectedConfigurationVersion: version }, this.admin()).pipe(this.handle());
  }
  dissociateResource(projectId: string, resourceId: string,
                     version: number): Observable<CatalogMutationResponse> {
    return this.http.delete<CatalogMutationResponse>(`${this.url(projectId)}/resources/${encodeURIComponent(resourceId)}`,
      { ...this.admin(), body: { expectedConfigurationVersion: version } }).pipe(this.handle());
  }
  createKeyword(projectId: string, payload: RobotKeywordPayload): Observable<CatalogMutationResponse> {
    return this.http.post<CatalogMutationResponse>(`${this.url(projectId)}/keywords`, payload, this.admin())
      .pipe(this.handle());
  }
  updateKeyword(projectId: string, keywordId: string,
                payload: RobotKeywordPayload): Observable<CatalogMutationResponse> {
    return this.http.put<CatalogMutationResponse>(`${this.url(projectId)}/keywords/${encodeURIComponent(keywordId)}`,
      payload, this.admin()).pipe(this.handle());
  }
  setKeywordStatus(projectId: string, keywordId: string, active: boolean,
                   version: number): Observable<CatalogMutationResponse> {
    return this.http.patch<CatalogMutationResponse>(
      `${this.url(projectId)}/keywords/${encodeURIComponent(keywordId)}/status`,
      { active, expectedConfigurationVersion: version }, this.admin()).pipe(this.handle());
  }
  deleteKeyword(projectId: string, keywordId: string, version: number): Observable<CatalogMutationResponse> {
    return this.http.delete<CatalogMutationResponse>(`${this.url(projectId)}/keywords/${encodeURIComponent(keywordId)}`,
      { ...this.admin(), body: { expectedConfigurationVersion: version } }).pipe(this.handle());
  }
  updateProfile(projectId: string, catalogVersion: string, setup: string, teardown: string,
                version: number): Observable<CatalogMutationResponse> {
    return this.http.put<CatalogMutationResponse>(`${this.url(projectId)}/profile`, {
      catalogVersion, testSetupKeyword: setup, testTeardownKeyword: teardown,
      expectedConfigurationVersion: version
    }, this.admin()).pipe(this.handle());
  }
  validate(projectId: string, version: number): Observable<CatalogValidationMutationResponse> {
    return this.http.post<CatalogValidationMutationResponse>(`${this.url(projectId)}/validate`,
      { expectedConfigurationVersion: version }, this.admin()).pipe(this.handle());
  }
  activate(projectId: string, version: number): Observable<CatalogMutationResponse> {
    return this.http.post<CatalogMutationResponse>(`${this.url(projectId)}/activate`,
      { expectedConfigurationVersion: version }, this.admin()).pipe(this.handle());
  }
  deactivate(projectId: string, version: number): Observable<CatalogMutationResponse> {
    return this.http.post<CatalogMutationResponse>(`${this.url(projectId)}/deactivate`,
      { expectedConfigurationVersion: version }, this.admin()).pipe(this.handle());
  }

  prepareLocalDemo(projectId: string): Observable<LocalCatalogPreparationResponse> {
    return this.http.post<LocalCatalogPreparationResponse>(`${this.url(projectId)}/prepare-local`, null)
      .pipe(this.handle());
  }

  hasAdminToken(): boolean { return this.projects.getAdminToken().trim().length > 0; }
  private url(projectId: string): string {
    return `/api/test-projects/${encodeURIComponent(projectId)}/robot-catalog`;
  }
  private admin(): { headers: HttpHeaders } {
    return { headers: new HttpHeaders({ 'X-EduPilot-Admin-Token': this.projects.getAdminToken() }) };
  }
  private handle<T>() {
    return (source: Observable<T>) => source.pipe(catchError((error: HttpErrorResponse) => {
      const body = (error.error ?? {}) as CatalogApiError;
      const code = body.code ?? (error.status === 401 ? 'ADMIN_TOKEN_INVALID'
        : error.status === 503 ? 'ADMIN_API_DISABLED' : 'CATALOG_API_ERROR');
      return throwError(() => new RobotCatalogApiError(error.status, code,
        body.message ?? 'Le service des catalogues Robot est indisponible.', body.dependencies ?? [],
        body.field ?? body.path, body.issues ?? []));
    }));
  }
}
