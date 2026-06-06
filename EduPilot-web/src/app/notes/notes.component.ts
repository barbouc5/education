import { CommonModule } from '@angular/common';
import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { map } from 'rxjs';

import { ScholarApiService } from '../core/services/scholar-api.service';
import { PageHeaderComponent } from '../shared/ui/page-header.component';

@Component({
  selector: 'app-notes',
  standalone: true,
  imports: [CommonModule, FormsModule, PageHeaderComponent],
  template: `
    <app-page-header
      eyebrow="Evaluation"
      title="Notes et moyennes"
      subtitle="Saisie, consultation, moyennes ponderees et visualisation des performances.">
      <button class="primary-button" type="button">Saisir une note</button>
    </app-page-header>

    <section class="dashboard-grid">
      <article class="glass-panel form-card">
        <h3>Saisie rapide</h3>
        <label>Eleve <input [(ngModel)]="draft.eleve" placeholder="Nom de l'eleve" /></label>
        <label>Matiere <input [(ngModel)]="draft.cours" placeholder="Cours" /></label>
        <label>Note <input type="number" [(ngModel)]="draft.note" min="0" max="20" /></label>
        <button class="primary-button" type="button">Enregistrer</button>
      </article>

      <article class="glass-panel chart-card">
        <div class="section-heading">
          <span>Moyenne</span>
          <strong>{{ average$ | async }}/20</strong>
        </div>
        <div class="line-chart">
          <span style="--value: 42"></span>
          <span style="--value: 68"></span>
          <span style="--value: 56"></span>
          <span style="--value: 80"></span>
          <span style="--value: 74"></span>
        </div>
      </article>
    </section>

    <section class="glass-panel data-table">
      <div class="table-row head">
        <span>Eleve</span>
        <span>Cours</span>
        <span>Periode</span>
        <span>Note</span>
        <span>Commentaire</span>
      </div>
      <div class="table-row" *ngFor="let note of notes$ | async">
        <span>{{ note.eleveNomComplet || 'Scolarite #' + note.scolariteId }}</span>
        <span>{{ note.coursNom }}</span>
        <span>{{ note.periodeLibelle }}</span>
        <span><b>{{ note.valeur }}/20</b></span>
        <span>{{ note.commentaire }}</span>
      </div>
    </section>
  `
})
export class NotesComponent {
  private readonly api = inject(ScholarApiService);
  notes$ = this.api.notes();
  average$ = this.notes$.pipe(map((notes) => {
    const total = notes.reduce((sum, note) => sum + Number(note.valeur || 0), 0);
    return notes.length ? (total / notes.length).toFixed(1) : '0.0';
  }));
  draft = { eleve: '', cours: '', note: 14 };
}
