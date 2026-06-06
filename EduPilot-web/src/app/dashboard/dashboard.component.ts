import { CommonModule } from '@angular/common';
import { Component, inject } from '@angular/core';

import { ScholarApiService } from '../core/services/scholar-api.service';
import { KpiCardComponent } from '../shared/ui/kpi-card/kpi-card.component'; // Updated import
import { StatCardComponent } from '../shared/ui/stat-card/stat-card.component'; // New import
import { PageHeaderComponent } from '../shared/ui/page-header.component';

@Component({
  selector: 'app-dashboard',
  standalone: true,
  imports: [CommonModule, KpiCardComponent, StatCardComponent, PageHeaderComponent], // Updated imports
  template: `
    <app-page-header
      eyebrow="Command center"
      title="Dashboard temps reel"
      subtitle="Pilotage academique, alertes IA et indicateurs operationnels de Scholar MBA.">
      <button class="primary-button" type="button">Exporter le rapport</button>
    </app-page-header>

    <section class="metric-grid" *ngIf="stats$ | async as stats">
      <app-kpi-card icon="E" label="Eleves" [value]="stats.students" trend="+8 cette periode" />
      <app-kpi-card icon="C" label="Classes" [value]="stats.classes" trend="3 filieres actives" />
      <app-kpi-card icon="P" label="Enseignants" [value]="stats.teachers" trend="Charge equilibree" />
      <app-kpi-card icon="A" label="Absences" [value]="stats.absences" trend="-12% vs mois dernier" />
      <app-kpi-card icon="N" label="Notes saisies" [value]="stats.notes" trend="Synchronise REST" />
      <app-kpi-card icon="B" label="Bulletins" [value]="stats.generatedReports" trend="Generation IA prete" />
    </section>

    <section class="dashboard-grid">
      <article class="glass-panel chart-card">
        <div class="section-heading">
          <span>Evolution</span>
          <strong>Resultats par periode</strong>
        </div>
        <div class="bar-chart" aria-label="Evolution des resultats">
          <span style="--value: 58"><i>Jan</i></span>
          <span style="--value: 64"><i>Fev</i></span>
          <span style="--value: 62"><i>Mar</i></span>
          <span style="--value: 72"><i>Avr</i></span>
          <span style="--value: 78"><i>Mai</i></span>
          <span style="--value: 82"><i>Juin</i></span>
        </div>
      </article>

      <article class="glass-panel ai-panel">
        <div class="section-heading">
          <span>Alertes IA</span>
          <strong>Priorites pedagogiques</strong>
        </div>
        <app-stat-card *ngFor="let insight of insights$ | async"
                       [title]="insight.title"
                       [description]="insight.description"
                       [level]="insight.level" />
      </article>

      <article class="glass-panel performance-card">
        <div class="radial">
          <strong>14.8</strong>
          <span>Moyenne generale</span>
        </div>
        <div>
          <h3>Indice de performance</h3>
          <p>Les resultats progressent avec une meilleure regularite sur les classes Data et Strategy.</p>
        </div>
      </article>
    </section>
  `
})
export class DashboardComponent {
  private readonly api = inject(ScholarApiService);

  stats$ = this.api.dashboard();
  insights$ = this.api.insights();
}