import { CommonModule } from '@angular/common';
import { Component } from '@angular/core';

import { PageHeaderComponent } from '../shared/ui/page-header.component';

@Component({
  selector: 'app-administration',
  standalone: true,
  imports: [CommonModule, PageHeaderComponent],
  template: `
    <app-page-header
      eyebrow="Administration"
      title="Parametres de plateforme"
      subtitle="Etablissements, annees scolaires, roles, integrations et supervision.">
      <button class="primary-button" type="button">Sauvegarder</button>
    </app-page-header>

    <section class="settings-grid">
      <article class="glass-panel feature-card" *ngFor="let item of settings">
        <span class="card-kicker">{{ item.scope }}</span>
        <h3>{{ item.title }}</h3>
        <p>{{ item.description }}</p>
        <button class="ghost-button" type="button">Configurer</button>
      </article>
    </section>
  `
})
export class AdministrationComponent {
  settings = [
    { scope: 'Core', title: 'Annees scolaires', description: 'Periodes, semestres et calendrier pedagogique.' },
    { scope: 'Security', title: 'Roles et acces', description: 'Administrateurs, enseignants, scolarite et lecture seule.' },
    { scope: 'API', title: 'Integrations', description: 'Connexion backend Spring Boot, IA et exports PDF.' }
  ];
}
