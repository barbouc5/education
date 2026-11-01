import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { BehaviorSubject, Subscription } from 'rxjs';

export type SecurityAction = 'PROJECT_CREATE' | 'PROJECT_READ' | 'PROJECT_MANAGE' | 'CATALOG_READ' | 'CATALOG_MANAGE'
  | 'SCENARIO_CREATE' | 'SCENARIO_UPDATE' | 'SCENARIO_DELETE' | 'SCENARIO_ARCHIVE' | 'SCENARIO_VALIDATE'
  | 'SCENARIO_PREPARE' | 'SCENARIO_PUBLISH' | 'TEST_EXECUTE' | 'TEST_RESULT_READ';
export interface SecurityView {
  userId: string; authenticationMode: 'LOCAL' | 'SHARED'; projectId: string | null;
  roles: string[]; permissions: string[]; actions: SecurityAction[]; canCreateProject: boolean;
}
export interface SecurityState { loading: boolean; view?: SecurityView; error?: string; }

/** UI hints only. Never caches a credential or sends actor/permission headers. */
@Injectable({ providedIn: 'root' })
export class SecurityContextService {
  readonly states$ = new BehaviorSubject<Record<string, SecurityState>>({});
  selectedProject = '';
  private generation = 0;
  private readonly pending = new Map<string, Subscription>();
  private readonly http = inject(HttpClient);
  selectProject(projectId?: string): void {
    this.generation++;
    for (const request of this.pending.values()) request.unsubscribe();
    this.pending.clear(); this.selectedProject = projectId ?? ''; this.states$.next({});
    this.ensure(this.selectedProject);
  }
  ensure(projectId = this.selectedProject): void {
    if (!this.states$.value[projectId]) this.load(projectId);
  }
  load(projectId = this.selectedProject): void {
    this.pending.get(projectId)?.unsubscribe();
    const generation = this.generation;
    this.set(projectId, { loading: true });
    const params = projectId ? new HttpParams().set('projectId', projectId) : new HttpParams();
    const request = this.http.get<SecurityView>('/api/security/me', { params }).subscribe({
      next: view => {
        if (generation !== this.generation) return;
        if (!view || view.projectId !== (projectId || null) || !Array.isArray(view.actions) || !Array.isArray(view.permissions)
            || !view.userId || !['LOCAL', 'SHARED'].includes(view.authenticationMode)) {
          this.set(projectId, { loading: false, error: 'Contexte de sécurité incohérent. Actions indisponibles.' }); return;
        }
        this.set(projectId, { loading: false, view });
      },
      error: (error: HttpErrorResponse) => {
        if (generation !== this.generation) return;
        this.set(projectId, { loading: false, error: error.status === 401 ? 'Identité non reconnue. Actions indisponibles.'
          : error.status === 403 ? 'Accès refusé pour ce projet.' : 'Contexte de sécurité indisponible. Réessayez.' });
      }
    });
    this.pending.set(projectId, request);
  }
  can(action: SecurityAction, projectId = this.selectedProject): boolean {
    const view = this.states$.value[projectId]?.view;
    return action === 'PROJECT_CREATE' ? view?.canCreateProject === true : view?.actions.includes(action) === true;
  }
  refused(status: number, projectId?: string): void {
    if (status === 401) {
      this.generation++;
      for (const request of this.pending.values()) request.unsubscribe();
      this.pending.clear();
      const state = { loading: false, error: 'Identité non reconnue. Actions indisponibles.' };
      this.states$.next(Object.fromEntries(Object.keys(this.states$.value).map(key => [key, state])));
    } else if (projectId) {
      this.pending.get(projectId)?.unsubscribe();
      this.set(projectId, { loading: false, error: 'Accès refusé pour ce projet. Rechargez les autorisations.' });
    }
  }
  private set(projectId: string, state: SecurityState): void {
    this.states$.next({ ...this.states$.value, [projectId]: state });
  }
}
