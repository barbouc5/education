import { CommonModule } from '@angular/common';
import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { map } from 'rxjs';

import { ScholarApiService } from '../core/services/scholar-api.service';
import { PageHeaderComponent } from '../shared/ui/page-header.component';

@Component({
  selector: 'app-absences',
  standalone: true,
  imports: [CommonModule, FormsModule, PageHeaderComponent],
  template: `
    <app-page-header
      eyebrow="Absences"
      title="Historique et saisie"
      subtitle="Suivi des absences, justification, statistiques et alertes de recurrence.">
      <button class="primary-button" type="button">Declarer</button>
    </app-page-header>

    <section class="dashboard-grid">
      <article class="glass-panel form-card">
        <h3>Saisie absence</h3>
        <label>Eleve <input [(ngModel)]="draft.eleve" placeholder="Nom de l'eleve" /></label>
        <label>Date <input type="date" [(ngModel)]="draft.date" /></label>
        <label>Motif <input [(ngModel)]="draft.motif" placeholder="Motif" /></label>
        <button class="primary-button" type="button">Enregistrer</button>
      </article>

      <article class="glass-panel ai-panel">
        <div class="section-heading">
          <span>Statistiques</span>
          <strong>{{ unjustified$ | async }} non justifiees</strong>
        </div>
        <p class="muted">Detection proactive des eleves a risque par correlation notes / absences.</p>
      </article>
    </section>

    <section class="glass-panel data-table">
      <div class="table-row head">
        <span>Eleve</span>
        <span>Classe</span>
        <span>Date</span>
        <span>Motif</span>
        <span>Statut</span>
      </div>
      <div class="table-row" *ngFor="let absence of absences$ | async">
        <span>{{ absence.eleveNomComplet }}</span>
        <span>{{ absence.classeLibelle }}</span>
        <span>{{ absence.dateAbsence }}</span>
        <span>{{ absence.motif }}</span>
        <span class="status" [class.ok]="absence.justifiee">{{ absence.justifiee ? 'Justifiee' : 'A verifier' }}</span>
      </div>
    </section>
  `
})
export class AbsencesComponent {
  private readonly api = inject(ScholarApiService);
  absences$ = this.api.absences();
  unjustified$ = this.absences$.pipe(map((items) => items.filter((item) => !item.justifiee).length));
  draft = { eleve: '', date: '2026-06-04', motif: '' };
}
