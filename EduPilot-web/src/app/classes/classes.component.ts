import { CommonModule } from '@angular/common';
import { Component, inject } from '@angular/core';

import { ScholarApiService } from '../core/services/scholar-api.service';
import { PageHeaderComponent } from '../shared/ui/page-header.component';

@Component({
  selector: 'app-classes',
  standalone: true,
  imports: [CommonModule, PageHeaderComponent], // Removed MetricCardComponent
  template: `
    <app-page-header
      eyebrow="Classes"
      title="Composition et statistiques"
      subtitle="Vue effectifs, enseignants rattaches, filieres et performance par classe.">
      <button class="primary-button" type="button">Nouvelle classe</button>
    </app-page-header>

    <section class="card-grid">
      <article class="glass-panel feature-card" *ngFor="let classe of classes$ | async">
        <div class="card-kicker">{{ classe.code }}</div>
        <h3>{{ classe.libelle }}</h3>
        <p>{{ classe.filiereNom }} - {{ classe.degreNom }}</p>
        <div class="mini-metrics">
          <span><b>{{ classe.effectif }}</b><small>Effectif</small></span>
          <span><b>{{ classe.moyenne }}/20</b><small>Moyenne</small></span>
          <span><b>{{ classe.anneeScolaireCode }}</b><small>Annee</small></span>
        </div>
        <div class="progress"><i [style.width.%]="((classe.moyenne || 0) / 20) * 100"></i></div>
      </article>
    </section>
  `
})
export class ClassesComponent {
  private readonly api = inject(ScholarApiService);
  classes$ = this.api.classes();
}