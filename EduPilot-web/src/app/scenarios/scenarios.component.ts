import { CommonModule } from '@angular/common';
import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { finalize } from 'rxjs';

import { GenerateRobotScenarioResponse } from '../core/models/robot-scenario.models';
import {
  RobotScenarioService,
  RobotScenarioServiceError
} from '../core/services/robot-scenario.service';
import { PageHeaderComponent } from '../shared/ui/page-header.component';

@Component({
  selector: 'app-scenarios',
  standalone: true,
  imports: [CommonModule, FormsModule, PageHeaderComponent],
  template: `
    <app-page-header
      eyebrow="Tests fonctionnels"
      title="Generateur de scenarios Robot"
      subtitle="Decrivez en francais le parcours metier a verifier dans EduPilot.">
    </app-page-header>

    <section class="scenario-editor glass-panel">
      <label for="business-scenario">Scenario metier</label>
      <textarea
        id="business-scenario"
        name="businessScenario"
        rows="9"
        maxlength="4000"
        placeholder="Exemple : ouvrir la page des eleves, verifier le shell EduPilot puis verifier le titre de la page."
        [ngModel]="scenario"
        (ngModelChange)="onScenarioChange($event)"
        [disabled]="loading"
        aria-describedby="scenario-help scenario-count">
      </textarea>

      <div class="editor-meta">
        <p id="scenario-help">Le scenario doit contenir entre 10 et 4 000 caracteres.</p>
        <span id="scenario-count" [class.limit-reached]="scenario.length === maxLength">
          {{ scenario.length }} / {{ maxLength }}
        </span>
      </div>

      <p class="validation-message" *ngIf="scenario.length > 0 && !isScenarioValid">
        Saisissez au moins 10 caracteres et un contenu non vide.
      </p>

      <div class="editor-actions">
        <button
          class="primary-button"
          type="button"
          [disabled]="!isScenarioValid || loading"
          (click)="generate()">
          {{ loading ? 'Generation en cours...' : 'Generer' }}
        </button>
      </div>
    </section>

    <section class="error-panel" role="alert" *ngIf="errorMessage">
      <strong>Generation impossible</strong>
      <p>{{ errorMessage }}</p>
    </section>

    <ng-container *ngIf="result as generated">
      <section class="result-heading">
        <div>
          <p class="eyebrow">Resultat valide</p>
          <h3>{{ generated.plan.name }}</h3>
        </div>
        <button class="primary-button" type="button" (click)="download(generated)">
          Telecharger {{ generated.fileName }}
        </button>
      </section>

      <div class="preview-grid">
        <article class="preview-panel glass-panel">
          <h3>Plan JSON</h3>
          <pre>{{ formattedPlan }}</pre>
        </article>

        <article class="preview-panel glass-panel">
          <h3>Fichier Robot Framework</h3>
          <pre>{{ generated.robotSource }}</pre>
        </article>
      </div>

      <aside class="placement-note">
        Le fichier genere importe <code>../resources/common.robot</code>. Placez-le dans
        <code>EduPilot-web/e2e/tests</code> pour utiliser les ressources Robot actuelles.
      </aside>
    </ng-container>
  `,
  styles: [`
    .scenario-editor { padding: 22px; }
    .scenario-editor label { display: block; margin-bottom: 10px; font-weight: 700; }
    textarea {
      width: 100%;
      resize: vertical;
      padding: 14px;
      border: 1px solid var(--color-border-separator);
      border-radius: 12px;
      color: var(--color-text-primary);
      background: var(--color-surface);
      line-height: 1.5;
    }
    textarea:focus { outline: 2px solid var(--color-accent-indigo); outline-offset: 2px; }
    textarea:disabled { cursor: wait; opacity: 0.75; }
    .editor-meta, .editor-actions, .result-heading {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 16px;
    }
    .editor-meta { color: var(--color-text-secondary); font-size: 13px; }
    .editor-meta p { margin: 8px 0; }
    .editor-actions { justify-content: flex-end; margin-top: 14px; }
    button:disabled { cursor: not-allowed; opacity: 0.55; transform: none; }
    .validation-message { margin: 4px 0; color: var(--color-status-danger-text); }
    .limit-reached { color: var(--color-status-warning-text); font-weight: 700; }
    .error-panel {
      padding: 16px 18px;
      border: 1px solid var(--color-status-danger-text);
      border-radius: var(--border-radius-lg);
      color: var(--color-status-danger-text);
      background: var(--color-status-danger-bg);
    }
    .error-panel p { margin: 6px 0 0; }
    .result-heading { margin-top: 6px; }
    .result-heading h3 { margin: 4px 0 0; }
    .preview-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; }
    .preview-panel { min-width: 0; padding: 18px; }
    .preview-panel h3 { margin-top: 0; }
    pre {
      max-height: 460px;
      margin: 0;
      overflow: auto;
      padding: 14px;
      border-radius: 10px;
      color: var(--color-text-primary);
      background: var(--color-bg-app);
      font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
      font-size: 13px;
      line-height: 1.5;
      white-space: pre-wrap;
      overflow-wrap: anywhere;
    }
    .placement-note {
      padding: 14px 16px;
      border-left: 4px solid var(--color-accent-indigo);
      border-radius: 8px;
      color: var(--color-text-secondary);
      background: var(--color-surface);
    }
    code { color: var(--color-text-primary); font-weight: 700; }
    @media (max-width: 980px) {
      .preview-grid { grid-template-columns: 1fr; }
      .result-heading { align-items: flex-start; flex-direction: column; }
    }
  `]
})
export class ScenariosComponent {
  readonly maxLength = 4_000;
  private readonly minLength = 10;
  private readonly scenarioService = inject(RobotScenarioService);

  scenario = '';
  loading = false;
  result?: GenerateRobotScenarioResponse;
  formattedPlan = '';
  errorMessage = '';

  get isScenarioValid(): boolean {
    return this.scenario.length >= this.minLength &&
      this.scenario.length <= this.maxLength &&
      this.scenario.trim().length > 0;
  }

  onScenarioChange(value: string): void {
    this.scenario = value;
    this.clearGeneration();
  }

  generate(): void {
    if (!this.isScenarioValid || this.loading) {
      return;
    }

    this.loading = true;
    this.clearGeneration();
    this.scenarioService.generate(this.scenario).pipe(
      finalize(() => this.loading = false)
    ).subscribe({
      next: (result) => {
        this.result = result;
        this.formattedPlan = JSON.stringify(result.plan, null, 2);
      },
      error: (error: unknown) => {
        this.errorMessage = error instanceof RobotScenarioServiceError
          ? error.message
          : 'Une erreur inattendue empeche la generation du scenario.';
      }
    });
  }

  download(result: GenerateRobotScenarioResponse): void {
    const blob = new Blob([result.robotSource], { type: 'text/plain;charset=utf-8' });
    const temporaryUrl = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = temporaryUrl;
    link.download = result.fileName;
    link.click();
    URL.revokeObjectURL(temporaryUrl);
  }

  private clearGeneration(): void {
    this.result = undefined;
    this.formattedPlan = '';
    this.errorMessage = '';
  }
}
