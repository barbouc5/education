import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';

import { AvailableTestEngine, DEFAULT_TEST_ENGINE, EnvironmentPayload, ProjectPayload, TestEnvironment, TestProject } from '../models/project.models';

export function normalizeProjectPayload(payload: ProjectPayload): ProjectPayload {
  return {
    technicalKey: payload.technicalKey.trim(),
    name: payload.name.trim(),
    description: payload.description?.trim() || null,
    applicationType: payload.applicationType.trim(),
    active: payload.active,
    testEngine: payload.testEngine ?? DEFAULT_TEST_ENGINE,
    projectRevision: payload.projectRevision
  };
}

@Injectable({ providedIn: 'root' })
export class TestProjectService {
  private readonly endpoint = '/api/test-projects';

  constructor(private readonly http: HttpClient) {
    // Erase credentials saved by older UI versions; never read them back.
    try {
      if (typeof sessionStorage !== 'undefined') sessionStorage.removeItem('edupilot-admin-token');
    } catch { /* Storage may be disabled; authorization never depends on its contents. */ }
  }

  listTestEngines(): Observable<AvailableTestEngine[]> {
    return this.http.get<AvailableTestEngine[]>(`${this.endpoint}/test-engines`);
  }
  listProjects(): Observable<TestProject[]> { return this.http.get<TestProject[]>(this.endpoint); }
  listEnvironments(projectId: string): Observable<TestEnvironment[]> {
    return this.http.get<TestEnvironment[]>(`${this.endpoint}/${encodeURIComponent(projectId)}/environments`);
  }
  createProject(payload: ProjectPayload): Observable<TestProject> {
    return this.http.post<TestProject>(this.endpoint, normalizeProjectPayload(payload),
      { headers: this.adminHeaders() });
  }
  updateProject(projectId: string, payload: ProjectPayload): Observable<TestProject> {
    return this.http.put<TestProject>(`${this.endpoint}/${encodeURIComponent(projectId)}`,
      normalizeProjectPayload(payload),
      { headers: this.adminHeaders() });
  }
  createEnvironment(projectId: string, payload: EnvironmentPayload): Observable<TestEnvironment> {
    return this.http.post<TestEnvironment>(`${this.endpoint}/${encodeURIComponent(projectId)}/environments`, payload,
      { headers: this.adminHeaders() });
  }
  updateEnvironment(projectId: string, environmentId: string,
                    payload: EnvironmentPayload): Observable<TestEnvironment> {
    return this.http.put<TestEnvironment>(
      `${this.endpoint}/${encodeURIComponent(projectId)}/environments/${encodeURIComponent(environmentId)}`,
      payload, { headers: this.adminHeaders() }
    );
  }
  // Transitional source compatibility: credentials are now exclusively server-side.
  getAdminToken(): string { return ''; }

  private adminHeaders(): HttpHeaders {
    return new HttpHeaders();
  }
}
