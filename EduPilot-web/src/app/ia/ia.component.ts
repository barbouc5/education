import { CommonModule } from '@angular/common';
import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ScholarApiService } from '../core/services/scholar-api.service';
import { PageHeaderComponent } from '../shared/ui/page-header.component';
import { AiCommentComponent } from './ui/ai-comment/ai-comment.component';
import { StatCardComponent } from '../shared/ui/stat-card/stat-card.component';

interface AiTableData {
  headers: string[];
  rows: string[][];
}

@Component({
  selector: 'app-ia',
  standalone: true,
  imports: [CommonModule, FormsModule, PageHeaderComponent, AiCommentComponent, StatCardComponent],
  template: `
    <app-page-header eyebrow="Intelligence artificielle" title="Copilote pédagogique" subtitle="Générateur de texte libre et analyse proactive.">
      <button class="primary-button" type="button" (click)="generate()" [disabled]="loading">Générer</button>
    </app-page-header>

    <section class="ai-workbench">
      <article class="glass-panel prompt-panel">
        <h3>Prompt pédagogique libre</h3>
        <textarea [(ngModel)]="prompt" rows="10" placeholder="Saisissez votre demande ici..."></textarea>
        <button class="primary-button" type="button" (click)="generate()" [disabled]="loading">
          {{ getButtonText() }}
        </button>
      </article>

      <article *ngIf="tableData as table; else textResult" class="glass-panel result-panel">
        <div class="result-heading">
          <h3>Sortie IA</h3>
          <span>{{ table.rows.length }} résultat(s)</span>
        </div>
        <div class="table-container">
          <table>
            <thead>
              <tr>
                <th *ngFor="let header of table.headers" scope="col">{{ formatHeader(header) }}</th>
              </tr>
            </thead>
            <tbody>
              <tr *ngFor="let row of table.rows">
                <td *ngFor="let value of row">{{ value || '—' }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </article>
      <ng-template #textResult>
        <app-ai-comment [comment]="result"></app-ai-comment>
      </ng-template>

      <article class="glass-panel ai-panel">
        <div class="section-heading">
          <span>Insights</span>
          <strong>Analyse proactive</strong>
        </div>
        <app-stat-card *ngFor="let insight of insights$ | async" [title]="insight.title" [description]="insight.description" [level]="insight.level" />
      </article>
    </section>
  `,
  styles: [`
    .result-panel { min-width: 0; overflow: hidden; }
    .result-heading { display: flex; align-items: center; justify-content: space-between; gap: 1rem; margin-bottom: 1rem; }
    .result-heading h3 { margin: 0; }
    .result-heading span { border-radius: 999px; background: #e8f3f6; color: #16566b; padding: .4rem .75rem; font-size: .8rem; font-weight: 700; }
    .table-container { max-width: 100%; overflow-x: auto; border: 1px solid #dbe5ea; border-radius: 12px; }
    table { width: 100%; border-collapse: collapse; text-align: left; font-size: .9rem; }
    th, td { padding: .85rem 1rem; border-bottom: 1px solid #e8eef1; white-space: nowrap; }
    th { background: #edf5f7; color: #23485e; }
    tbody tr:nth-child(even) { background: #f8fbfc; }
    tbody tr:hover { background: #eaf4f7; }
    tbody tr:last-child td { border-bottom: 0; }
  `]
})
export class IaComponent {
  private readonly api = inject(ScholarApiService);

  prompt = '';
  result = 'La réponse de l\'IA s\'affichera ici.';
  tableData: AiTableData | null = null;
  loading = false;
  insights$ = this.api.insights();

  getButtonText(): string {
    return this.loading ? 'Génération en cours...' : "Envoyer à l'IA";
  }

  formatHeader(header: string): string {
    return header.replace(/([a-z])([A-Z])/g, '$1 $2').replace(/_/g, ' ');
  }

  generate(): void {
    if (!this.prompt.trim()) {
      this.tableData = null;
      this.result = 'Veuillez saisir un prompt.';
      return;
    }

    this.loading = true;
    this.tableData = null;
    this.result = 'L\'IA réfléchit...';

    this.api.generateFreePrompt(this.prompt).subscribe({
      next: (res) => {
        this.result = res;
        this.tableData = this.parseTable(res);
      },
      error: (err) => {
        this.tableData = null;
        this.result = `Une erreur est survenue lors de la communication avec l'IA.`;
        this.loading = false;
        console.error('IaComponent error:', err);
      },
      complete: () => {
        this.loading = false;
      }
    });
  }

  private parseTable(response: string): AiTableData | null {
    if (typeof response !== 'string') {
      return null;
    }
    const lines = response.trim().split(/\r?\n/).map(line => line.trim()).filter(Boolean);
    if (lines.length < 2 || !lines[0].includes('|')) {
      return null;
    }

    const headers = lines[0].split('|').map(value => value.trim());
    if (headers.length < 2 || headers.some(header => !header)) {
      return null;
    }

    const rows = lines.slice(1).map(line => line.split('|').map(value => value.trim()));
    return rows.some(row => row.length !== headers.length) ? null : { headers, rows };
  }
}
