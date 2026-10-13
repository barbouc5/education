import { CommonModule } from '@angular/common';
import { Component, inject, OnInit } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { BehaviorSubject, combineLatest, map, Observable, switchMap, tap, filter, distinctUntilChanged, take, of, catchError } from 'rxjs';

import { Eleve } from '../core/models/scholar.models';
import { ScholarApiService } from '../core/services/scholar-api.service';
import { PageHeaderComponent } from '../shared/ui/page-header.component';
import { StudentTableComponent } from './ui/student-table/student-table.component';
import { SearchBarComponent } from '../shared/ui/search-bar/search-bar.component';
import { FilterPanelComponent } from '../shared/ui/filter-panel/filter-panel.component';

@Component({
  selector: 'app-eleves',
  standalone: true,
  imports: [CommonModule, FormsModule, PageHeaderComponent, StudentTableComponent, SearchBarComponent, FilterPanelComponent],
  template: `
    <app-page-header
      eyebrow="Gestion des eleves"
      title="Suivi individuel premium"
      subtitle="Recherche, filtres, fiche detaillee, notes, absences et historique scolaire.">
      <button class="primary-button" type="button">Nouvel eleve</button>
    </app-page-header>

    <section class="toolbar glass-panel">
      <app-search-bar placeholder="Rechercher un eleve..." [(query)]="query" (queryChange)="query$.next($event)" />
      <app-filter-panel [options]="riskOptions" [(selectedFilter)]="risk" (filterChange)="risk$.next($event)" />
    </section>

    <section class="split-view">
      <app-student-table [students]="filtered$ | async" (selectStudent)="onSelectStudent($event)" />

      <aside class="glass-panel detail-card" *ngIf="selectedStudent$ | async as selected">
        <div class="profile-orb">{{ initials(selected) }}</div>
        <h3>{{ selected.prenom }} {{ selected.nom }}</h3>
        <p>{{ selected.email }}</p>
        <div class="detail-grid">
          <span><b>{{ selected.classeLibelle }}</b><small>Classe actuelle</small></span>
          <span><b>{{ selected.moyenne }}/20</b><small>Moyenne</small></span>
          <span><b>{{ selected.absences }}</b><small>Absences</small></span>
          <span><b>{{ selected.risque }}</b><small>Risque IA</small></span>
        </div>
        <div class="timeline">
          <strong>Historique scolaire</strong>
          <p>Semestre 1 synchronise. Bulletins, notes et absences consolides automatiquement.</p>
        </div>

        <div class="ai-comment-block glass-panel">
          <strong>Commentaire IA</strong>
          <p *ngIf="aiCommentLoading$ | async; else commentContent">
            <span class="loading-indicator">Génération du commentaire IA...</span>
          </p>
          <ng-template #commentContent>
            <p>{{ currentAiComment }}</p>
          </ng-template>
        </div>
      </aside>
    </section>
  `,
  styles: [`
    .ai-comment-block { margin-top: 1rem; padding: 1rem; border-radius: 8px; background-color: var(--glass-panel-bg); }
    .ai-comment-block strong { display: block; margin-bottom: 0.5rem; }
    .loading-indicator { font-style: italic; color: #888; }
  `]
})
export class ElevesComponent implements OnInit {
  private readonly api = inject(ScholarApiService);

  query = '';
  risk = 'tous';
  query$ = new BehaviorSubject('');
  risk$ = new BehaviorSubject('tous');
  eleves$!: Observable<Eleve[]>;
  filtered$!: Observable<Eleve[]>;

  private _selectedStudent = new BehaviorSubject<Eleve | undefined>(undefined);
  selectedStudent$ = this._selectedStudent.asObservable();
  selectedAiComment$: Observable<string> | undefined;
  aiCommentLoading$ = new BehaviorSubject<boolean>(false);
  currentAiComment: string | null = null;

  riskOptions = [
    { label: 'Tous les risques', value: 'tous' },
    { label: 'Risque faible', value: 'faible' },
    { label: 'Risque moyen', value: 'moyen' },
    { label: 'Risque eleve', value: 'eleve' }
  ];

  ngOnInit(): void {
    this.eleves$ = this.api.eleves();
    this.filtered$ = combineLatest([this.eleves$, this.query$, this.risk$]).pipe(
      map(([eleves, query, risk]) => eleves.filter(e => {
        const text = `${e.nom} ${e.prenom} ${e.numeroEleve} ${e.classeLibelle}`.toLowerCase();
        return text.includes(query.toLowerCase()) && (risk === 'tous' || e.risque === risk);
      }))
    );

    this.eleves$.pipe(take(1)).subscribe(eleves => {
      if (eleves?.length > 0) this.onSelectStudent(eleves[0]);
    });
  }

  onSelectStudent(eleve: Eleve): void {
    if (this._selectedStudent.getValue()?.id === eleve.id) return;
    this._selectedStudent.next(eleve);
    this.currentAiComment = null;
    this.aiCommentLoading$.next(true);
    this.api.generateAiCommentForStudent(eleve).subscribe({
      next: (comment) => {
        this.currentAiComment = comment;
        this.aiCommentLoading$.next(false);
      },
      error: () => {
        this.currentAiComment = "Commentaire IA indisponible";
        this.aiCommentLoading$.next(false);
      }
    });
  }

  initials(eleve: Eleve): string {
    return `${eleve.prenom?.[0] ?? ''}${eleve.nom?.[0] ?? ''}`.toUpperCase();
  }
}
