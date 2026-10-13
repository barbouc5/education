import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable, catchError, map, of, shareReplay } from 'rxjs';

import { Eleve, DashboardStats, Classe, Enseignant, Cours, Note, Absence, Bulletin, AiInsight } from '../models/scholar.models';
import { CommentaireRequest, CommentaireResponse } from '../models/ai.models';
import { mockEleves, mockStats, mockClasses, mockEnseignants, mockCours, mockNotes, mockAbsences, mockBulletins, mockInsights } from '../data/mock-data';

@Injectable({ providedIn: 'root' })
export class ScholarApiService {
  private readonly baseUrl = '/api';
  private readonly aiServiceUrl = '/api/commentaires';
  private aiCommentCache = new Map<number, Observable<string>>();

  private _eleves$: Observable<Eleve[]>;

  constructor(private readonly http: HttpClient) {
    this._eleves$ = this.getList<Eleve>('eleves', mockEleves).pipe(
      map((items) => this.enrichEleves(items)),
      shareReplay(1)
    );
  }

  eleves(): Observable<Eleve[]> {
    return this._eleves$;
  }

  generateComment(nomEleve: string, moyenne: number, matiere: string, nbAbsences: number): Observable<string> {
    const requestBody: CommentaireRequest = { nomEleve, moyenne, matiere, nbAbsences };
    return this.http.post<CommentaireResponse>(this.aiServiceUrl, requestBody).pipe(
      map((response) => response.commentaire),
      catchError(() => of("Commentaire IA indisponible."))
    );
  }

  generateFreePrompt(prompt: string): Observable<string> {
    return this.http.post<CommentaireResponse>(`${this.aiServiceUrl}/libre`, { prompt }).pipe(
      map((response) => response.commentaire),
      catchError(() => of("Erreur : Impossible de générer la réponse IA."))
    );
  }

  generateAiCommentForStudent(eleve: Eleve): Observable<string> {
    if (this.aiCommentCache.has(eleve.id)) {
      return this.aiCommentCache.get(eleve.id)!;
    }
    const obs = this.generateComment(eleve.nom, eleve.moyenne ?? 0, "Général", eleve.absences ?? 0).pipe(shareReplay(1));
    this.aiCommentCache.set(eleve.id, obs);
    return obs;
  }

  private getList<T>(resource: string, fallback: T[]): Observable<T[]> {
    return this.http.get<T[]>(`${this.baseUrl}/${resource}`).pipe(
      catchError((err) => {
        console.warn(`Impossible de récupérer ${resource} depuis le backend, utilisation du mock.`, err);
        return of(fallback);
      })
    );
  }

  private enrichEleves(items: Eleve[]): Eleve[] {
    // On ne mocke que si la liste est vide.
    // Si on a des données réelles, on les garde telles quelles.
    if (!items || items.length === 0) return mockEleves;

    return items.map(eleve => ({
      ...eleve,
      // On peut ajouter ici des champs par défaut si manquants en base
      moyenne: eleve.moyenne ?? 0,
      absences: eleve.absences ?? 0,
      risque: eleve.risque ?? 'faible'
    }));
  }

  dashboard(): Observable<DashboardStats> { return this.http.get<Partial<DashboardStats>>(`${this.baseUrl}/analytics/dashboard`).pipe(map(s => ({...mockStats, ...s})), catchError(() => of(mockStats))); }
  insights(): Observable<AiInsight[]> { return of(mockInsights); }
  classes(): Observable<Classe[]> { return this.getList<Classe>('classes', mockClasses); }
  enseignants(): Observable<Enseignant[]> { return this.getList<Enseignant>('enseignants', mockEnseignants); }
  cours(): Observable<Cours[]> { return this.getList<Cours>('cours', mockCours); }
  notes(): Observable<Note[]> { return this.getList<Note>('notes', mockNotes); }
  absences(): Observable<Absence[]> { return this.getList<Absence>('absences', mockAbsences); }
  bulletins(): Observable<Bulletin[]> { return this.getList<Bulletin>('bulletins', mockBulletins); }
}
