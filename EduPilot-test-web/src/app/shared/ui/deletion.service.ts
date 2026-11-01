import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';

export type DeletionType = 'PROJECT' | 'SCENARIO' | 'VERSION' | 'KEYWORD' | 'ARGUMENT' | 'CATALOG';
export interface DeletionKey { projectId: string; type: DeletionType; parentId?: string; itemId?: string; }
export interface DeletionOptions { name: string; token: string; allowed: boolean; blockers: string[]; archivable?: boolean; }

@Injectable({ providedIn: 'root' })
export class DeletionService {
  private readonly http = inject(HttpClient);
  options(key: DeletionKey) {
    let params = new HttpParams().set('type', key.type);
    if (key.parentId) params = params.set('parentId', key.parentId);
    if (key.itemId) params = params.set('itemId', key.itemId);
    return this.http.get<DeletionOptions>(this.base(key) + '/deletion-options', { params });
  }
  eligibility(key: DeletionKey) {
    let params = new HttpParams().set('type', key.type);
    if (key.parentId) params = params.set('parentId', key.parentId);
    if (key.itemId) params = params.set('itemId', key.itemId);
    return this.http.get<DeletionOptions>(this.base(key) + '/deletion-eligibility', {
      params
    });
  }
  projectOptions(projectId: string) {
    return this.http.get<DeletionOptions>(this.base({ projectId, type: 'PROJECT' }) + '/project-deletion-options', {});
  }
  delete(key: DeletionKey, options: DeletionOptions, name: string) {
    const id = encodeURIComponent(key.itemId ?? ''), parent = encodeURIComponent(key.parentId ?? '');
    const suffix = { PROJECT: '', SCENARIO: '/scenarios/' + id,
      VERSION: '/scenarios/' + parent + '/versions/' + id,
      KEYWORD: '/robot-catalog/keywords/' + id + '/permanent',
      ARGUMENT: '/robot-catalog/keywords/' + parent + '/arguments/' + id,
      CATALOG: '/robot-catalog/configuration' }[key.type];
    return this.http.delete<void>(this.base(key) + suffix, {
      body: { confirmationName: name, expectedToken: options.token }
    });
  }
  archive(key: DeletionKey) {
    return this.http.post<void>(this.base(key) + '/scenarios/' + encodeURIComponent(key.itemId ?? '') + '/archive', {});
  }
  private base(key: DeletionKey): string { return '/api/test-projects/' + encodeURIComponent(key.projectId); }
}

/** Only permission responses describe a permission refusal. Network/5xx never imply eligibility. */
export function projectDeletionFailure(response: { status?: number; error?: { code?: string; message?: string } }): string {
  if (response.status === 403) return 'Suppression impossible : vous ne disposez pas des droits nécessaires pour ce projet.';
  if (response.status === 401) return 'Suppression impossible : votre identité n’est pas reconnue. Rechargez la page ou contactez l’administrateur.';
  if (response.error?.code === 'ADMIN_API_DISABLED') return 'Suppression impossible : les opérations administratives sont désactivées sur le serveur.';
  return 'Impossible de vérifier les conditions de suppression. Réessayez ultérieurement.';
}

/** Shared, fail-closed diagnostics for non-project deletion controls. */
export function deletionFailure(response: { status?: number; error?: { code?: string; message?: string; dependencies?: string[] } }): string {
  if (response.status === 401) return 'Suppression impossible : votre identité n’est pas reconnue. Rechargez la page ou contactez l’administrateur.';
  if (response.status === 403) return 'Suppression impossible : vous ne disposez pas des autorisations nécessaires pour ce projet.';
  if (response.status === 404) return response.error?.message || 'Suppression impossible : cet élément est introuvable dans ce projet.';
  if (response.status === 409) {
    if (response.error?.dependencies?.length) return 'Suppression impossible : ' + response.error.dependencies.join(' ');
    return response.error?.message || 'Les données ont changé. Rechargez les conditions de suppression.';
  }
  if (response.error?.code === 'ADMIN_API_DISABLED') return 'Suppression impossible : les opérations administratives sont désactivées sur le serveur.';
  return 'Impossible de vérifier les conditions de suppression. Réessayez ultérieurement.';
}
