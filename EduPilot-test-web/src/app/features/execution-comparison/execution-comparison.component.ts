import { CommonModule } from '@angular/common';
import { Component, OnDestroy, inject } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Subject, combineLatest, takeUntil } from 'rxjs';

import { ExecutionComparisonSnapshot, RobotExecutionComparison } from '../../core/models/robot-execution-history.models';
import { ProjectContextService } from '../../core/services/project-context.service';
import { RobotExecutionHistoryService } from '../../core/services/robot-execution-history.service';
import { PageHeaderComponent } from '../../shared/ui/page-header.component';
import {
  BusinessDifference,
  businessDifferences,
  comparisonErrorMessage,
  comparisonRows,
  formatDuration,
  formatLocalDate,
  reportRows,
  shortId,
  statusLabel,
  statusTone,
  technicalRows,
  toggleTechnicalDetails,
  versionLabel
} from './execution-comparison.ui';

@Component({
  selector: 'app-execution-comparison',
  standalone: true,
  imports: [CommonModule, RouterLink, PageHeaderComponent],
  template: `
    <app-page-header
      eyebrow="Exécutions"
      title="Comparer deux exécutions"
      subtitle="Lecture seule : comparaison de faits persistés.">
    </app-page-header>

    <p class="back"><a [routerLink]="returnRoute" [queryParams]="returnContext">← Retour au contexte précédent</a></p>
    <p class="error" role="alert" *ngIf="error">{{ error }}</p>
    <p class="loading" *ngIf="loading">Chargement de la comparaison…</p>

    <section class="comparison" *ngIf="comparison as c">
      <div class="execution-cards" aria-label="Synthèse des exécutions">
        <article class="execution-card" *ngFor="let side of sides(c)">
          <p class="eyebrow">{{ side.label }}</p>
          <h2>{{ scenarioName(side.snapshot) }}</h2>
          <p class="version">{{ version(side.snapshot) }}</p>
          <p [class]="statusClass(side.snapshot)">
            <span aria-hidden="true">{{ statusIcon(side.snapshot) }}</span>
            {{ status(side.snapshot) }}
          </p>
          <dl>
            <div><dt>Mise en file</dt><dd>{{ localDate(side.snapshot.queuedAt) }}</dd></div>
            <div><dt>Durée</dt><dd>{{ duration(side.snapshot.durationMillis) }}</dd></div>
            <div><dt>Environnement</dt><dd>{{ short(side.snapshot.environmentId) }}</dd></div>
          </dl>
        </article>
      </div>

      <section class="business-summary" aria-labelledby="summary-title">
        <h2 id="summary-title">Résumé des différences</h2>
        <p class="summary-intro">Les différences décrivent les données enregistrées ; elles n’établissent pas la cause d’un échec.</p>
        <div class="summary-grid">
          <article *ngFor="let difference of business(c)"
            [class.different]="difference.state === 'different'"
            [class.unavailable]="difference.state === 'unavailable'">
            <h3>{{ difference.label }}</h3>
            <p><strong>{{ difference.left }}</strong><span aria-hidden="true"> → </span><strong>{{ difference.right }}</strong></p>
            <small *ngIf="difference.note">{{ difference.note }}</small>
          </article>
        </div>
      </section>

      <section aria-labelledby="detail-title">
        <h2 id="detail-title">Comparaison détaillée</h2>
        <div class="table-scroll ui-table-scroll" role="region" aria-label="Comparaison des données persistées" tabindex="0">
          <table>
            <thead><tr><th>Champ</th><th>Référence</th><th>Comparaison</th><th>État</th></tr></thead>
            <tbody>
              <tr *ngFor="let row of detailRows" [class.different]="different(c, row.key)">
                <th>{{ row.label }}</th>
                <td>{{ display(c.left, row.key, row.kind) }}</td>
                <td>{{ display(c.right, row.key, row.kind) }}</td>
                <td><span class="comparison-state" [class.changed]="different(c, row.key)">{{ different(c, row.key) ? 'Différent' : 'Identique' }}</span></td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section aria-labelledby="reports-title">
        <h2 id="reports-title">Métadonnées des rapports</h2>
        <p class="hint">Ces informations attestent seulement que des métadonnées ont été enregistrées. Elles ne prouvent ni l’accès au fichier ni le résultat Robot.</p>
        <div class="table-scroll ui-table-scroll" role="region" aria-label="Comparaison des données persistées" tabindex="0">
          <table>
            <thead><tr><th>Rapport</th><th>Référence</th><th>Comparaison</th></tr></thead>
            <tbody><tr *ngFor="let row of reports(c)"><th>{{ row.label }}</th><td>{{ row.left }}</td><td>{{ row.right }}</td></tr></tbody>
          </table>
        </div>
      </section>

      <section class="technical">
        <button type="button" class="technical-toggle" (click)="toggleTechnicalDetails()"
          [attr.aria-expanded]="technicalOpen" aria-controls="technical-details">
          Détails techniques <span aria-hidden="true">{{ technicalOpen ? '▾' : '▸' }}</span>
        </button>
        <div id="technical-details" *ngIf="technicalOpen">
          <p class="hint">Les identifiants, empreintes et dates ISO complètes sont affichés pour faciliter le diagnostic.</p>
          <div class="technical-columns">
            <section *ngFor="let side of sides(c)">
              <h3>{{ side.label }}</h3>
              <dl class="technical-list">
                <div *ngFor="let row of technical">
                  <dt>{{ row.label }}</dt>
                  <dd>
                    <code>{{ technicalValue(side.snapshot, row.key) }}</code>
                    <button type="button" class="secondary-button copy" [disabled]="!copyable(side.snapshot, row.key)"
                      (click)="copy(technicalValue(side.snapshot, row.key))">Copier</button>
                  </dd>
                </div>
              </dl>
              <h4>Empreintes et rapports</h4>
              <ul>
                <li *ngFor="let report of side.snapshot.reports">
                  <strong>{{ report.reportType }}</strong><br><code>{{ report.sha256 }}</code>
                  <button type="button" class="secondary-button copy" (click)="copy(report.sha256)">Copier SHA-256</button>
                </li>
                <li *ngIf="!side.snapshot.reports.length">Aucune métadonnée enregistrée.</li>
              </ul>
            </section>
          </div>
          <p class="copied" role="status" *ngIf="copied">Valeur copiée.</p>
        </div>
      </section>
    </section>
  `,
  styles: [`
    :host { display: block; color: var(--color-text-primary); }
    .back a { color: #155e75; font-weight: 600; }
    .loading, .hint, .summary-intro { color: var(--color-text-secondary); }
    .error { border-left: 4px solid #b42318; background: #fef3f2; color: #7a271a; padding: 12px; }
    .execution-cards, .summary-grid, .technical-columns { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; }
    .execution-card, .business-summary, .comparison > section { border: 1px solid var(--color-border-separator); border-radius: 12px; background: #fff; padding: 20px; margin: 20px 0; box-shadow: 0 1px 2px #1018280d; }
    .execution-card h2 { margin: 4px 0; font-size: 1.15rem; }
    .eyebrow, .version { margin: 0; color: var(--color-text-secondary); font-size: .9rem; }
    .status { display: inline-block; padding: 6px 10px; border-radius: 999px; font-weight: 700; }
    .status.success { color: var(--color-status-success-text); background: var(--color-status-success-bg); }
    .status.failure { color: var(--color-status-danger-text); background: var(--color-status-danger-bg); }
    .status.neutral { color: #344054; background: #f2f4f7; }
    .execution-card dl { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; margin: 16px 0 0; }
    .execution-card dl div:last-child { grid-column: 1 / -1; }
    dt { color: var(--color-text-secondary); font-size: .85rem; }
    dd { margin: 3px 0 0; overflow-wrap: anywhere; }
    .summary-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); margin-top: 14px; }
    .summary-grid article { border: 1px solid var(--color-border-separator); border-radius: 8px; padding: 12px; }
    .summary-grid h3 { margin: 0; font-size: .95rem; }
    .summary-grid p { margin: 8px 0; }
    .summary-grid .different { border-left: 4px solid #a15c00; background: #fff8eb; }
    .summary-grid .unavailable { background: #f8fafc; color: var(--color-text-secondary); }
    .table-scroll { overflow-x: auto; }
    table { width: 100%; border-collapse: collapse; min-width: 640px; }
    th, td { padding: 10px; border-bottom: 1px solid #d7dee7; text-align: left; vertical-align: top; overflow-wrap: anywhere; }
    .different th, .different td { background: #fff8eb; }
    .comparison-state { font-weight: 600; color: #067647; }
    .comparison-state.changed { color: #a15c00; }
    .technical-toggle { width: 100%; text-align: left; border: 0; background: transparent; font: inherit; font-weight: 700; cursor: pointer; padding: 0; }
    .technical-list > div { margin: 12px 0; }
    .technical-list dd { display: flex; gap: 8px; align-items: flex-start; }
    .technical-list code, li code { word-break: break-all; }
    .copy { font: inherit; font-size: .82rem; border: 1px solid #98a2b3; background: #fff; border-radius: 5px; padding: 3px 6px; cursor: pointer; }
    .copy:disabled { cursor: not-allowed; opacity: .5; }
    .copied { color: #067647; font-weight: 600; }
    @media (max-width: 720px) {
      .execution-cards, .summary-grid, .technical-columns { grid-template-columns: 1fr; }
      .execution-card dl { grid-template-columns: 1fr; }
      .execution-card dl div:last-child { grid-column: auto; }
      .comparison > section, .execution-card { padding: 14px; }
    }
  `]
})
export class ExecutionComparisonComponent implements OnDestroy {
  private readonly context = inject(ProjectContextService);
  private readonly route = inject(ActivatedRoute);
  private readonly api = inject(RobotExecutionHistoryService);
  private readonly destroy$ = new Subject<void>();
  private comparisonGeneration = 0;
  private requestedProjectId?: string;

  comparison?: RobotExecutionComparison;
  error = '';
  loading = false;
  technicalOpen = false;
  copied = false;
  readonly detailRows = comparisonRows();
  readonly technical = technicalRows();

  get returnContext(): Record<string, string> {
    const query = this.route.snapshot?.queryParamMap;
    const context: Record<string, string> = {};
    if (!query) return context;
    for (const key of ['projectId', 'scenarioId', 'versionId']) {
      const value = query.get(key);
      if (value) context[key] = value;
    }
    return context;
  }
  get returnRoute(): string { return this.returnContext['scenarioId'] ? '/scenarios' : '/execution-history'; }

  constructor() {
    this.route.queryParamMap.pipe(takeUntil(this.destroy$)).subscribe(params => {
      this.requestedProjectId = params.get('projectId') ?? undefined;
      this.selectLinkedProject();
    });
    this.context.projects$.pipe(takeUntil(this.destroy$)).subscribe(() => this.selectLinkedProject());
    combineLatest([this.context.project$, this.route.queryParamMap])
      .pipe(takeUntil(this.destroy$))
      .subscribe(([project, params]) => {
        if (this.requestedProjectId && project?.id !== this.requestedProjectId) {
          ++this.comparisonGeneration; this.comparison = undefined; this.loading = false;
          if (this.context.projects$.value.length && !this.context.projects$.value.some(item => item.id === this.requestedProjectId))
            this.error = `Le projet demandé (${this.requestedProjectId}) est absent ou inaccessible.`;
          return;
        }
        this.loadComparison(project, params.get('left'), params.get('right'));
      });
  }

  sides(comparison: RobotExecutionComparison) {
    return [{ label: 'Référence', snapshot: comparison.left }, { label: 'Comparaison', snapshot: comparison.right }];
  }

  status(snapshot: ExecutionComparisonSnapshot): string { return statusLabel(snapshot.status); }
  statusClass(snapshot: ExecutionComparisonSnapshot): string { return `status ${statusTone(snapshot.status)}`; }
  statusIcon(snapshot: ExecutionComparisonSnapshot): string {
    return statusTone(snapshot.status) === 'success' ? '✓' : statusTone(snapshot.status) === 'failure' ? '!' : '•';
  }
  scenarioName(snapshot: ExecutionComparisonSnapshot): string { return snapshot.scenarioId ? `Scénario ${shortId(snapshot.scenarioId)}` : 'Scénario indisponible'; }
  version(snapshot: ExecutionComparisonSnapshot): string { return versionLabel(snapshot); }
  short(value: string | null | undefined): string { return shortId(value); }
  localDate(value: string | null | undefined): string { return formatLocalDate(value); }
  duration(value: number | null | undefined): string { return formatDuration(value); }
  business(comparison: RobotExecutionComparison): BusinessDifference[] { return businessDifferences(comparison); }
  reports(comparison: RobotExecutionComparison) { return reportRows(comparison.left, comparison.right); }
  different(comparison: RobotExecutionComparison, key: string): boolean { return comparison.differences.some(difference => difference.field === key); }

  display(snapshot: ExecutionComparisonSnapshot, key: string, kind: 'date' | 'duration' | 'text'): string {
    const value = (snapshot as unknown as Record<string, unknown>)[key];
    if (kind === 'date') return formatLocalDate(value as string | null);
    if (kind === 'duration') return formatDuration(value as number | null);
    if (key === 'status') return statusLabel(value as string | null);
    if (key === 'scenarioVersionNumber') return value === null || value === undefined ? 'Indisponible' : `V${value}`;
    return value === null || value === undefined || value === '' ? 'Indisponible' : String(value);
  }

  technicalValue(snapshot: ExecutionComparisonSnapshot, key: string): string {
    const value = (snapshot as unknown as Record<string, unknown>)[key];
    return value === null || value === undefined || value === '' ? 'Indisponible' : String(value);
  }
  copyable(snapshot: ExecutionComparisonSnapshot, key: string): boolean { return this.technicalValue(snapshot, key) !== 'Indisponible'; }

  async copy(value: string): Promise<void> {
    if (value === 'Indisponible' || !navigator.clipboard) return;
    try { await navigator.clipboard.writeText(value); this.copied = true; } catch { this.copied = false; }
  }
  toggleTechnicalDetails(): void { this.technicalOpen = toggleTechnicalDetails(this.technicalOpen); this.copied = false; }
  ngOnDestroy(): void { ++this.comparisonGeneration; this.destroy$.next(); this.destroy$.complete(); }

  private loadComparison(project: { id: string } | undefined, left: string | null, right: string | null): void {
    const generation = ++this.comparisonGeneration;
    this.comparison = undefined;
    this.error = '';
    this.technicalOpen = false;
    if (!project) { this.error = 'Sélectionnez un projet.'; return; }
    if (!left || !right) { this.error = 'Deux identifiants d’exécution sont requis.'; return; }
    this.loading = true;
    this.api.compare(project.id, left, right).pipe(takeUntil(this.destroy$)).subscribe({
      next: value => {
        if (generation !== this.comparisonGeneration || project.id !== this.context.project$.value?.id) return;
        this.comparison = value; this.loading = false;
      },
      error: response => { if (generation === this.comparisonGeneration) { this.loading = false; this.error = comparisonErrorMessage(response.status); } }
    });
  }

  private selectLinkedProject(): void {
    const projectId = this.requestedProjectId;
    if (!projectId || this.context.project$.value?.id === projectId) return;
    const requested = this.context.projects$.value.find(item => item.id === projectId);
    if (requested) this.context.selectProject(requested);
    else if (this.context.projects$.value.length) this.context.selectProject(undefined);
  }
}
