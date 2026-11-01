import { FrenchDatePipe } from '../../shared/ui/french-date.pipe';
import { CommonModule } from '@angular/common';
import { Component, OnDestroy, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Subject, finalize, merge, takeUntil, tap, timer } from 'rxjs';

import {
  ROBOT_STATUS_LABELS, RobotExecutionResponse, RobotExecutionStatus, RobotReportType,
  TERMINAL_ROBOT_STATUSES, canStartRobotExecution, isValidPublishedSuiteName
} from '../../core/models/robot-execution.models';
import { GenerateRobotScenarioResponse } from '../../core/models/robot-scenario.models';
import { RobotExecutionService, RobotExecutionServiceError } from '../../core/services/robot-execution.service';
import { RobotExecutionTracker } from '../../core/services/robot-execution-tracker.service';
import { RobotScenarioService, RobotScenarioServiceError } from '../../core/services/robot-scenario.service';
import { ProjectContextService } from '../../core/services/project-context.service';
import { PageHeaderComponent } from '../../shared/ui/page-header.component';

@Component({
  selector: 'app-scenarios',
  standalone: true,
  imports: [CommonModule, FrenchDatePipe, FormsModule, PageHeaderComponent],
  template: `
    <app-page-header eyebrow="Tests fonctionnels" title="Générateur de scénarios Robot"
      subtitle="Décrivez en français le parcours métier à vérifier dans EduPilot.">
    </app-page-header>

    <section class="context-warning" *ngIf="!robotContextReady">
      <strong>Projet non prêt pour Robot Framework</strong>
      <p *ngIf="currentProject; else missingContext">
        {{ currentProject.name }} peut être configuré, mais ses catalogues, ressources et règles Robot seront disponibles
        dans les phases 4.3 et 4.4. La génération et l’exécution sont désactivées.
      </p>
      <ng-template #missingContext><p>Sélectionnez un projet actif et un environnement actif.</p></ng-template>
    </section>

    <section class="scenario-editor glass-panel">
      <label for="business-scenario">Description métier</label>
      <textarea id="business-scenario" name="businessScenario" rows="9" maxlength="4000"
        placeholder="Exemple : ouvrir la page des élèves, vérifier le shell EduPilot puis vérifier le titre de la page."
        [ngModel]="scenario" (ngModelChange)="onScenarioChange($event)" [disabled]="loading"
        aria-describedby="scenario-help scenario-count"></textarea>
      <div class="editor-meta">
        <p id="scenario-help">Le scénario doit contenir entre 10 et 4 000 caractères.</p>
        <span id="scenario-count" [class.limit-reached]="scenario.length === maxLength">
          {{ scenario.length }} / {{ maxLength }}
        </span>
      </div>
      <p class="validation-message" *ngIf="scenario.length > 0 && !isScenarioValid">
        Saisissez au moins 10 caractères et un contenu non vide.
      </p>
      <div class="editor-actions">
        <button class="primary-button" type="button" [disabled]="!isScenarioValid || loading" (click)="generate()">
          {{ loading ? 'Génération en cours...' : 'Générer' }}
        </button>
      </div>
    </section>

    <section class="error-panel" role="alert" *ngIf="errorMessage">
      <strong>Génération impossible</strong><p>{{ errorMessage }}</p>
    </section>

    <ng-container *ngIf="result as generated">
      <section class="result-heading">
        <div>
          <p class="eyebrow">Scénario validé</p>
          <h3>{{ generated.plan.name }}</h3>
          <p class="business-description">{{ generatedBusinessDescription }}</p>
          <p class="file-name"><strong>Fichier :</strong> {{ generated.fileName }}</p>
          <span class="publication-status" [class.published]="isPublishedExecutable">
            {{ isPublishedExecutable ? 'Publié et prêt à exécuter' : 'Non disponible pour exécution' }}
          </span>
        </div>
        <div class="result-actions">
          <button class="secondary-button" type="button" (click)="download(generated)">Télécharger le fichier</button>
          <button class="primary-button" type="button" [disabled]="!canStartExecution" (click)="startExecution()">
            {{ executionStarting ? 'Démarrage...' : 'Exécuter le test' }}
          </button>
        </div>
      </section>

      <section class="steps-panel glass-panel">
        <h3>Étapes du scénario</h3>
        <ol><li *ngFor="let step of generated.plan.steps">
          <strong>{{ step.keyword }}</strong><span *ngIf="step.arguments.length"> — {{ step.arguments.join(', ') }}</span>
        </li></ol>
      </section>

      <div class="preview-grid">
        <article class="preview-panel glass-panel"><h3>Plan JSON</h3><pre>{{ formattedPlan }}</pre></article>
        <article class="preview-panel glass-panel"><h3>Fichier Robot Framework</h3><pre>{{ generated.robotSource }}</pre></article>
      </div>

      <aside class="placement-note" *ngIf="isPublishedExecutable; else unpublishedNote">
        Ce fichier a été publié de façon sécurisée et peut être exécuté par le Robot Runner.
      </aside>
      <ng-template #unpublishedNote><aside class="placement-note warning">
        Le fichier n’a pas été publié. Son exécution est désactivée.
      </aside></ng-template>
    </ng-container>

    <section class="error-panel" role="alert" *ngIf="executionError">
      <strong>Exécution impossible</strong><p>{{ executionError }}</p>
    </section>

    <section class="execution-panel glass-panel" *ngIf="execution as currentExecution" aria-live="polite">
      <div class="execution-heading">
        <div><p class="eyebrow">Exécution Robot Framework</p><h3>{{ executionStatusLabel(currentExecution.status) }}</h3></div>
        <span class="status-badge" [attr.data-status]="currentExecution.status">
          {{ executionStatusLabel(currentExecution.status) }}
        </span>
      </div>
      <dl class="execution-details">
        <div><dt>Identifiant</dt><dd>{{ currentExecution.id }}</dd></div>
        <div><dt>Fichier</dt><dd>{{ currentExecution.suite }}</dd></div>
        <div *ngIf="currentExecution.startedAt"><dt>Début</dt><dd>{{ currentExecution.startedAt | frenchDate }}</dd></div>
        <div *ngIf="currentExecution.finishedAt"><dt>Fin</dt><dd>{{ currentExecution.finishedAt | frenchDate }}</dd></div>
        <div *ngIf="executionDuration !== null"><dt>Durée</dt><dd>{{ executionDuration }} s</dd></div>
        <div *ngIf="currentExecution.exitCode !== null"><dt>Code de sortie</dt><dd>{{ currentExecution.exitCode }}</dd></div>
      </dl>
      <p class="execution-message">{{ currentExecution.message }}</p>
      <p class="polling-indicator" *ngIf="polling">Actualisation automatique en cours…</p>
      <div class="report-actions" *ngIf="isExecutionTerminal(currentExecution.status)">
        <button type="button" class="secondary-button" (click)="openHtmlReport('report.html')"
          [disabled]="isReportLoading('report.html')">Voir le rapport</button>
        <button type="button" class="secondary-button" (click)="openHtmlReport('log.html')"
          [disabled]="isReportLoading('log.html')">Voir les détails d’exécution</button>
        <button type="button" class="secondary-button" (click)="downloadXmlReport()"
          [disabled]="isReportLoading('output.xml')">Télécharger le résultat XML</button>
      </div>
    </section>
  `,
  styles: [`
    .scenario-editor, .execution-panel, .steps-panel { padding: 22px; }
    .context-warning { padding: 16px; border: 1px solid var(--color-status-warning-text); border-radius: 12px;
      color: var(--color-status-warning-text); background: var(--color-status-warning-bg); }
    .context-warning p { margin: 6px 0 0; }
    .scenario-editor label { display: block; margin-bottom: 10px; font-weight: 700; }
    textarea { width: 100%; resize: vertical; padding: 14px; border: 1px solid var(--color-border-separator);
      border-radius: 12px; color: var(--color-text-primary); background: var(--color-surface); line-height: 1.5; }
    textarea:focus { outline: 2px solid var(--color-accent-indigo); outline-offset: 2px; }
    textarea:disabled { cursor: wait; opacity: 0.75; }
    .editor-meta, .editor-actions, .result-heading, .execution-heading, .result-actions, .report-actions {
      display: flex; align-items: center; justify-content: space-between; gap: 16px; }
    .editor-meta { color: var(--color-text-secondary); font-size: 13px; }
    .editor-meta p { margin: 8px 0; }
    .editor-actions { justify-content: flex-end; margin-top: 14px; }
    button:disabled { cursor: not-allowed; opacity: 0.55; transform: none; }
    .validation-message { margin: 4px 0; color: var(--color-status-danger-text); }
    .limit-reached { color: var(--color-status-warning-text); font-weight: 700; }
    .error-panel { padding: 16px 18px; border: 1px solid var(--color-status-danger-text);
      border-radius: var(--border-radius-lg); color: var(--color-status-danger-text); background: var(--color-status-danger-bg); }
    .error-panel p { margin: 6px 0 0; }
    .result-heading { align-items: flex-start; margin-top: 6px; }
    .result-heading h3, .execution-heading h3 { margin: 4px 0; }
    .result-actions, .report-actions { justify-content: flex-end; flex-wrap: wrap; }
    .business-description, .file-name { color: var(--color-text-secondary); }
    .publication-status { display: inline-flex; padding: 5px 10px; border-radius: 999px;
      color: var(--color-status-warning-text); background: var(--color-status-warning-bg); font-size: 13px; font-weight: 700; }
    .publication-status.published { color: var(--color-status-success-text); background: var(--color-status-success-bg); }
    .steps-panel ol { margin-bottom: 0; padding-left: 24px; }
    .steps-panel li + li { margin-top: 8px; }
    .preview-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; }
    .preview-panel { min-width: 0; padding: 18px; }
    .preview-panel h3 { margin-top: 0; }
    pre { max-height: 460px; margin: 0; overflow: auto; padding: 14px; border-radius: 10px;
      color: var(--color-text-primary); background: var(--color-bg-app);
      font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 13px;
      line-height: 1.5; white-space: pre-wrap; overflow-wrap: anywhere; }
    .placement-note { padding: 14px 16px; border-left: 4px solid var(--color-status-success-text);
      border-radius: 8px; color: var(--color-text-secondary); background: var(--color-surface); }
    .placement-note.warning { border-left-color: var(--color-status-warning-text); }
    .execution-details { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 14px; margin: 18px 0; }
    .execution-details div { min-width: 0; }
    .execution-details dt { color: var(--color-text-secondary); font-size: 12px; font-weight: 700; }
    .execution-details dd { margin: 4px 0 0; overflow-wrap: anywhere; }
    .status-badge { padding: 7px 12px; border-radius: 999px; font-weight: 700; background: var(--color-bg-app); }
    .status-badge[data-status='PASSED'] { color: var(--color-status-success-text); background: var(--color-status-success-bg); }
    .status-badge[data-status='FAILED'], .status-badge[data-status='ERROR'], .status-badge[data-status='TIMED_OUT'] {
      color: var(--color-status-danger-text); background: var(--color-status-danger-bg); }
    .execution-message, .polling-indicator { color: var(--color-text-secondary); }
    @media (max-width: 980px) { .preview-grid, .execution-details { grid-template-columns: 1fr; }
      .result-heading, .execution-heading { align-items: flex-start; flex-direction: column; }
      .result-actions, .report-actions { justify-content: flex-start; } }
  `]
})
export class ScenariosComponent implements OnDestroy {
  readonly maxLength = 4_000;
  private readonly minLength = 10;
  private readonly maxTrackingDurationMs = 10 * 60 * 1_000;
  private readonly scenarioService = inject(RobotScenarioService);
  private readonly projectContext = inject(ProjectContextService);
  private readonly executionService = inject(RobotExecutionService);
  private readonly executionTracker = inject(RobotExecutionTracker);
  private readonly executionStop$ = new Subject<void>();
  private readonly destroy$ = new Subject<void>();

  scenario = '';
  generatedBusinessDescription = '';
  loading = false;
  result?: GenerateRobotScenarioResponse;
  formattedPlan = '';
  errorMessage = '';
  execution?: RobotExecutionResponse;
  executionStarting = false;
  polling = false;
  executionError = '';
  readonly reportLoading = new Set<RobotReportType>();

  constructor() {
    merge(this.projectContext.project$, this.projectContext.environment$).pipe(
      takeUntil(this.destroy$)
    ).subscribe(() => this.clearGeneration());
  }

  get currentProject() { return this.projectContext.project$.value; }
  get currentEnvironment() { return this.projectContext.environment$.value; }
  get robotContextReady(): boolean {
    return !!this.currentProject?.active && !!this.currentProject.robotConfigured && !!this.currentEnvironment?.active;
  }

  get isScenarioValid(): boolean {
    return this.robotContextReady && this.scenario.length >= this.minLength
      && this.scenario.length <= this.maxLength && this.scenario.trim().length > 0;
  }

  get isPublishedExecutable(): boolean {
    return this.result?.published === true && isValidPublishedSuiteName(this.result.fileName);
  }

  get canStartExecution(): boolean {
    return canStartRobotExecution(
      this.result?.published === true,
      this.result?.fileName,
      this.executionStarting,
      this.polling
    );
  }

  get executionDuration(): number | null {
    if (!this.execution?.startedAt || !this.execution.finishedAt) return null;
    const duration = Date.parse(this.execution.finishedAt) - Date.parse(this.execution.startedAt);
    return Number.isFinite(duration) && duration >= 0 ? Math.round(duration / 100) / 10 : null;
  }

  onScenarioChange(value: string): void { this.scenario = value; this.clearGeneration(); }

  generate(): void {
    if (!this.isScenarioValid || this.loading) return;
    this.loading = true;
    this.clearGeneration();
    const requestedScenario = this.scenario;
    this.scenarioService.generate(requestedScenario, this.currentProject?.id, this.currentEnvironment?.id)
      .pipe(finalize(() => this.loading = false)).subscribe({
      next: (result) => {
        this.result = result;
        this.generatedBusinessDescription = requestedScenario;
        this.formattedPlan = JSON.stringify(result.plan, null, 2);
      },
      error: (error: unknown) => {
        this.errorMessage = error instanceof RobotScenarioServiceError
          ? error.message : 'Une erreur inattendue empêche la génération du scénario.';
      }
    });
  }

  startExecution(): void {
    if (!this.canStartExecution || !this.result) {
      if (!this.isPublishedExecutable) this.executionError = 'Ce scénario n’est pas publié et ne peut pas être exécuté.';
      return;
    }
    this.stopExecutionTracking();
    this.execution = undefined;
    this.executionError = '';
    this.executionStarting = true;
    if (this.result.projectId !== this.currentProject?.id || this.result.environmentId !== this.currentEnvironment?.id) {
      this.executionError = 'Le contexte a changé depuis la génération. Générez de nouveau le scénario.';
      return;
    }
    this.executionService.startExecution(this.result.fileName, this.result.projectId, this.result.environmentId).pipe(
      finalize(() => this.executionStarting = false),
      takeUntil(merge(this.executionStop$, this.destroy$))
    ).subscribe({
      next: (execution) => {
        this.execution = execution;
        if (!this.isExecutionTerminal(execution.status)) this.followExecution(execution.id);
      },
      error: (error: unknown) => this.handleExecutionError(error)
    });
  }

  executionStatusLabel(status: RobotExecutionStatus): string { return ROBOT_STATUS_LABELS[status]; }
  isExecutionTerminal(status: RobotExecutionStatus): boolean { return TERMINAL_ROBOT_STATUSES.has(status); }
  isReportLoading(type: RobotReportType): boolean { return this.reportLoading.has(type); }

  openHtmlReport(type: 'report.html' | 'log.html'): void {
    if (!this.execution || !this.isExecutionTerminal(this.execution.status)) return;
    window.open(this.executionService.reportUrl(this.execution.id, type), '_blank', 'noopener,noreferrer');
  }

  downloadXmlReport(): void {
    this.loadReport('output.xml', (blob) => {
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = `robot-output-${this.execution?.id ?? 'execution'}.xml`;
      link.click();
      URL.revokeObjectURL(url);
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

  ngOnDestroy(): void {
    this.stopExecutionTracking();
    this.destroy$.next();
    this.destroy$.complete();
    this.executionStop$.complete();
  }

  private followExecution(id: string): void {
    this.polling = true;
    const trackingDeadline$ = timer(this.maxTrackingDurationMs).pipe(tap(() => {
      if (this.execution && !this.isExecutionTerminal(this.execution.status)) {
        this.executionError = 'Le suivi automatique a atteint sa durée maximale. Le test peut continuer côté serveur.';
      }
    }));
    this.executionTracker.track(id, merge(this.executionStop$, this.destroy$)).pipe(
      tap((execution) => this.execution = execution),
      takeUntil(trackingDeadline$),
      finalize(() => this.polling = false)
    ).subscribe({ error: (error: unknown) => this.handleExecutionError(error) });
  }

  private loadReport(type: RobotReportType, consume: (blob: Blob) => void): void {
    if (!this.execution || !this.isExecutionTerminal(this.execution.status) || this.reportLoading.has(type)) return;
    this.executionError = '';
    this.reportLoading.add(type);
    this.executionService.getReport(this.execution.id, type).pipe(
      finalize(() => this.reportLoading.delete(type)),
      takeUntil(merge(this.executionStop$, this.destroy$))
    ).subscribe({ next: consume, error: (error: unknown) => this.handleExecutionError(error) });
  }

  private handleExecutionError(error: unknown): void {
    this.stopExecutionTracking();
    this.executionError = error instanceof RobotExecutionServiceError
      ? error.message : 'Une erreur inattendue empêche l’exécution du test.';
  }

  private clearGeneration(): void {
    this.stopExecutionTracking();
    this.result = undefined;
    this.generatedBusinessDescription = '';
    this.formattedPlan = '';
    this.errorMessage = '';
    this.execution = undefined;
    this.executionStarting = false;
    this.executionError = '';
    this.reportLoading.clear();
  }

  private stopExecutionTracking(): void { this.executionStop$.next(); this.polling = false; }
}
