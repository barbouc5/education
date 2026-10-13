import { CommonModule } from '@angular/common';
import { Component, inject } from '@angular/core';

import { ScholarApiService } from '../core/services/scholar-api.service';
import { PageHeaderComponent } from '../shared/ui/page-header.component';

@Component({
  selector: 'app-enseignants',
  standalone: true,
  imports: [CommonModule, PageHeaderComponent],
  template: `
    <app-page-header
      eyebrow="Enseignants"
      title="Affectations et charge"
      subtitle="Matieres, disponibilites, classes affectees et charge d'enseignement.">
      <button class="primary-button" type="button">Ajouter</button>
    </app-page-header>

    <section class="glass-panel data-table">
      <div class="table-row head">
        <span>Enseignant</span>
        <span>Matieres</span>
        <span>Charge</span>
        <span>Statut</span>
      </div>
      <div class="table-row" *ngFor="let enseignant of enseignants$ | async">
        <span class="identity"><i>{{ enseignant.prenom?.[0] }}{{ enseignant.nom[0] }}</i><b>{{ enseignant.prenom }} {{ enseignant.nom }}</b><small>{{ enseignant.email }}</small></span>
        <span>{{ enseignant.matieres?.join(', ') || 'Affectation a definir' }}</span>
        <span><b>{{ enseignant.chargeHebdo || 0 }}h</b></span>
        <span><span class="status ok" *ngIf="enseignant.actif !== false">Actif</span><span class="status" *ngIf="enseignant.actif === false">Inactif</span></span>
      </div>
    </section>
  `
})
export class EnseignantsComponent {
  private readonly api = inject(ScholarApiService);
  enseignants$ = this.api.enseignants();
}
