import { CommonModule } from '@angular/common';
import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { BehaviorSubject, combineLatest, map } from 'rxjs';

import { Eleve } from '../core/models/scholar.models';
import { ScholarApiService } from '../core/services/scholar-api.service';
import { PageHeaderComponent } from '../shared/ui/page-header.component';
import { StudentTableComponent } from './ui/student-table/student-table.component';
import { SearchBarComponent } from '../shared/ui/search-bar/search-bar.component';
import { FilterPanelComponent } from '../shared/ui/filter-panel/filter-panel.component'; // Import FilterPanelComponent

@Component({
  selector: 'app-eleves',
  standalone: true,
  imports: [CommonModule, FormsModule, PageHeaderComponent, StudentTableComponent, SearchBarComponent, FilterPanelComponent], // Add FilterPanelComponent to imports
  template: `
    <app-page-header
      eyebrow="Gestion des eleves"
      title="Suivi individuel premium"
      subtitle="Recherche, filtres, fiche detaillee, notes, absences et historique scolaire.">
      <button class="primary-button" type="button">Nouvel eleve</button>
    </app-page-header>

    <section class="toolbar glass-panel">
      <app-search-bar
        placeholder="Rechercher un eleve..."
        [(query)]="query"
        (queryChange)="query$.next($event)">
      </app-search-bar>
      <app-filter-panel
        [options]="riskOptions"
        [(selectedFilter)]="risk"
        (filterChange)="risk$.next($event)">
      </app-filter-panel>
    </section>

    <section class="split-view">
      <app-student-table
        [students]="filtered$ | async"
        (selectStudent)="selected = $event">
      </app-student-table>

      <aside class="glass-panel detail-card" *ngIf="selected">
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
      </aside>
    </section>
  `
})
export class ElevesComponent {
  private readonly api = inject(ScholarApiService);

  query = '';
  risk = 'tous';
  query$ = new BehaviorSubject('');
  risk$ = new BehaviorSubject('tous');
  eleves$ = this.api.eleves();
  filtered$ = combineLatest([this.eleves$, this.query$, this.risk$]).pipe(
    map(([eleves, query, risk]) => eleves.filter((eleve) => {
      const text = `${eleve.nom} ${eleve.prenom} ${eleve.numeroEleve} ${eleve.classeLibelle}`.toLowerCase();
      return text.includes(query.toLowerCase()) && (risk === 'tous' || eleve.risque === risk);
    }))
  );
  selected?: Eleve;

  riskOptions = [
    { label: 'Tous les risques', value: 'tous' },
    { label: 'Risque faible', value: 'faible' },
    { label: 'Risque moyen', value: 'moyen' },
    { label: 'Risque eleve', value: 'eleve' }
  ];

  constructor() {
    this.eleves$.subscribe((eleves) => this.selected = eleves[0]);
  }

  initials(eleve: Eleve): string {
    return `${eleve.prenom?.[0] ?? ''}${eleve.nom?.[0] ?? ''}`.toUpperCase();
  }
}