import { CommonModule } from '@angular/common';
import { Component, inject } from '@angular/core';

import { ScholarApiService } from '../core/services/scholar-api.service';
import { PageHeaderComponent } from '../shared/ui/page-header.component';

@Component({
  selector: 'app-cours',
  standalone: true,
  imports: [CommonModule, PageHeaderComponent],
  template: `
    <app-page-header
      eyebrow="Cours"
      title="Matieres, horaires et affectations"
      subtitle="Organisation pedagogique des cours et coefficients academiques.">
      <button class="primary-button" type="button">Planifier</button>
    </app-page-header>

    <section class="course-grid">
      <article class="glass-panel course-card" *ngFor="let cours of cours$ | async">
        <span class="card-kicker">{{ cours.code }}</span>
        <h3>{{ cours.nom }}</h3>
        <p>{{ cours.enseignantNom || 'Enseignant a affecter' }}</p>
        <div class="mini-metrics">
          <span><b>{{ cours.coefficient }}</b><small>Coeff.</small></span>
          <span><b>{{ cours.horaire || 'TBD' }}</b><small>Horaire</small></span>
          <span><b>{{ cours.classeLibelle || 'Multi' }}</b><small>Classe</small></span>
        </div>
      </article>
    </section>
  `
})
export class CoursComponent {
  private readonly api = inject(ScholarApiService);
  cours$ = this.api.cours();
}
