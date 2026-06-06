import { CommonModule } from '@angular/common';
import { Component, Input } from '@angular/core';
import { Bulletin } from '../../../core/models/scholar.models';

@Component({
  selector: 'app-bulletin-preview',
  standalone: true,
  imports: [CommonModule],
  template: `
    <article class="bulletin-preview glass-panel" *ngIf="bulletin">
      <div class="bulletin-head">
        <div>
          <h3>Bulletin de {{ bulletin.eleveNomComplet }}</h3>
          <p>{{ bulletin.classeLibelle }} - {{ bulletin.periodeLibelle }}</p>
        </div>
        <strong>{{ bulletin.moyenneGenerale }}/20</strong>
      </div>

      <div class="section-heading">
        <span>Matieres</span>
        <strong>Details par matiere</strong>
      </div>

      <div class="data-table">
        <div class="table-row head">
          <span>Matiere</span>
          <span>Moyenne</span>
          <span>Commentaire</span>
        </div>
        <div class="table-row" *ngFor="let matiere of bulletin.matieres">
          <span>{{ matiere.coursNom }}</span>
          <span>{{ matiere.moyenne }}/20</span>
          <span>{{ matiere.commentaire }}</span>
        </div>
      </div>

      <div class="section-heading" style="margin-top: 22px;">
        <span>Commentaire general</span>
        <strong>Appreciation globale</strong>
      </div>
      <blockquote>{{ bulletin.commentaireGeneral }}</blockquote>

      <div class="actions-row" style="margin-top: 22px;">
        <button class="ghost-button">Telecharger PDF</button>
        <button class="primary-button">Imprimer</button>
      </div>
    </article>
  `
})
export class BulletinPreviewComponent {
  @Input() bulletin: Bulletin | null = null;
}