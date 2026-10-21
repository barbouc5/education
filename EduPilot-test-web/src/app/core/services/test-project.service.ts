import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';

import { EnvironmentPayload, ProjectPayload, TestEnvironment, TestProject } from '../models/project.models';

export function normalizeProjectPayload(payload: ProjectPayload): ProjectPayload {
  return {
    ...payload,
    technicalKey: payload.technicalKey.trim(),
    name: payload.name.trim(),
    description: payload.description?.trim() || null,
    applicationType: payload.applicationType.trim()
  };
}

@Injectable({ providedIn: 'root' })
export class TestProjectService {
  private readonly endpoint = '/api/test-projects';
  private readonly tokenKey = 'edupilot-admin-token';

  constructor(private readonly http: HttpClient) {}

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
  setAdminToken(token: string): void { sessionStorage.setItem(this.tokenKey, token); }
  getAdminToken(): string { return sessionStorage.getItem(this.tokenKey) ?? ''; }

  private adminHeaders(): HttpHeaders {
    return new HttpHeaders({ 'X-EduPilot-Admin-Token': this.getAdminToken() });
  }
}
