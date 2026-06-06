import { CommonModule } from '@angular/common';
import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { ScholarApiService } from '../core/services/scholar-api.service';
import { PageHeaderComponent } from '../shared/ui/page-header.component';
import { AiCommentComponent } from './ui/ai-comment/ai-comment.component'; // Import AiCommentComponent
import { StatCardComponent } from '../shared/ui/stat-card/stat-card.component'; // Import StatCardComponent

@Component({
  selector: 'app-ia',
  standalone: true,
  imports: [CommonModule, FormsModule, PageHeaderComponent, AiCommentComponent, StatCardComponent], // Add AiCommentComponent and StatCardComponent to imports
  template: `
    <app-page-header
      eyebrow="Intelligence artificielle"
      title="Copilote pedagogique"
      subtitle="Commentaires automatiques, suggestions, analyse de performance et detection des risques.">
      <button class="primary-button" type="button" (click)="generate()">Generer</button>
    </app-page-header>

    <section class="ai-workbench">
      <article class="glass-panel prompt-panel">
        <h3>Prompt pedagogique</h3>
        <textarea [(ngModel)]="prompt" rows="10"></textarea>
        <button class="primary-button" type="button" (click)="generate()" [disabled]="loading">
          {{ loading ? 'Generation...' : 'Generer un commentaire' }}
        </button>
      </article>

      <app-ai-comment [comment]="result"></app-ai-comment> <!-- Use AiCommentComponent -->

      <article class="glass-panel ai-panel">
        <div class="section-heading">
          <span>Insights</span>
          <strong>Analyse proactive</strong>
        </div>
        <app-stat-card *ngFor="let insight of insights$ | async"
                       [title]="insight.title"
                       [description]="insight.description"
                       [level]="insight.level" />
      </article>
    </section>
  `
})
export class IaComponent {
  private readonly api = inject(ScholarApiService);

  prompt = 'Genere une appreciation courte pour un eleve de MBA avec moyenne 14.8, progression stable et participation active.';
  result = 'Les suggestions IA apparaitront ici.';
  loading = false;
  insights$ = this.api.insights();

  generate(): void {
    this.loading = true;
    this.api.generateComment(this.prompt).subscribe((result) => {
      this.result = result;
      this.loading = false;
    });
  }
}