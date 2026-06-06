import { CommonModule } from '@angular/common';
import { Component, inject } from '@angular/core';
import { BehaviorSubject, combineLatest, map } from 'rxjs';

import { ScholarApiService } from '../core/services/scholar-api.service';
import { PageHeaderComponent } from '../shared/ui/page-header.component';
import { BulletinPreviewComponent } from './ui/bulletin-preview/bulletin-preview.component';
import { Bulletin } from '../core/models/scholar.models';

@Component({
  selector: 'app-bulletins',
  standalone: true,
  imports: [CommonModule, PageHeaderComponent, BulletinPreviewComponent],
  template: `
    <app-page-header
      eyebrow="Bulletins"
      title="Generation et previsualisation"
      subtitle="Historique, commentaires IA, edition et export PDF.">
      <button class="primary-button" type="button">Generer PDF</button>
    </app-page-header>

    <section class="split-view">
      <div class="glass-panel data-table">
        <div class="table-row head">
          <span>Eleve</span>
          <span>Periode</span>
          <span>Moyenne</span>
          <span>Actions</span>
        </div>
        <button class="table-row selectable"
                *ngFor="let bulletin of bulletins$ | async"
                type="button"
                [class.active]="selectedBulletin?.id === bulletin.id"
                (click)="selectedBulletin = bulletin">
          <span>{{ bulletin.eleveNomComplet }}</span>
          <span>{{ bulletin.periodeLibelle }}</span>
          <span><b>{{ bulletin.moyenneGenerale }}/20</b></span>
          <div class="actions-row">
            <button class="ghost-button">Voir</button>
          </div>
        </button>
      </div>

      <app-bulletin-preview [bulletin]="selectedBulletin"></app-bulletin-preview>
    </section>
  `
})
export class BulletinsComponent {
  private readonly api = inject(ScholarApiService);
  bulletins$ = this.api.bulletins();
  selectedBulletin: Bulletin | null = null;

  constructor() {
    this.bulletins$.subscribe(bulletins => {
      if (bulletins && bulletins.length > 0) {
        this.selectedBulletin = bulletins[0];
      }
    });
  }
}