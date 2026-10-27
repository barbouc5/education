import { CommonModule } from '@angular/common';
import { Component, OnDestroy, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Subject, takeUntil } from 'rxjs';
import { ExecutionHistoryFilters, PersistedExecutionReport, PersistedRobotExecution } from '../../core/models/robot-execution-history.models';
import { TestProject } from '../../core/models/project.models';
import { ProjectContextService } from '../../core/services/project-context.service';
import { RobotExecutionHistoryService } from '../../core/services/robot-execution-history.service';
import { PageHeaderComponent } from '../../shared/ui/page-header.component';
import { ExecutionComparisonSelection } from '../execution-comparison/execution-comparison.ui';

@Component({
  selector: 'app-execution-history', standalone: true,
  imports: [CommonModule, FormsModule, RouterLink, PageHeaderComponent],
  template: `
    <app-page-header eyebrow="Exécutions" title="Historique des exécutions"
      subtitle="Consultation lecture seule, isolée par projet."></app-page-header>
    <section class="project-context">
      <label for="history-project">Projet</label>
      <select id="history-project" [value]="project?.id ?? ''" (change)="changeProject($any($event.target).value)">
        <option value="">Sélectionner un projet</option>
        <option *ngFor="let option of projects" [value]="option.id">{{ option.name }}{{ option.active ? '' : ' · inactif' }}</option>
      </select>
    </section>
    <p class="error" *ngIf="error" role="alert">{{error}}</p>
    <p class="notice" *ngIf="selectionNotice">{{selectionNotice}}</p>
    <section *ngIf="project;else empty">
      <form (ngSubmit)="applyFilters()">
        <input name="scenario" [(ngModel)]="filters.scenarioId" placeholder="ID scénario">
        <input name="version" [(ngModel)]="filters.versionId" placeholder="ID version">
        <input name="environment" [(ngModel)]="filters.environmentId" placeholder="ID environnement (facultatif)" aria-label="Filtrer par environnement">
        <select name="status" [(ngModel)]="filters.status"><option value="">Tous statuts</option><option *ngFor="let s of statuses">{{s}}</option></select>
        <input name="from" type="datetime-local" [(ngModel)]="filters.from">
        <input name="to" type="datetime-local" [(ngModel)]="filters.to">
        <select name="sort" [(ngModel)]="filters.sort"><option value="queuedAt,desc">Mise en file récente</option><option value="finishedAt,desc">Fin récente</option><option value="status,asc">Statut</option></select>
        <button>Filtrer</button>
      </form>
      <p *ngIf="loading" role="status">Chargement de l’historique…</p>
      <p *ngIf="!loading">{{total}} exécution(s) — {{selectedIds.size}} sélectionnée(s) pour comparaison.</p>
      <button type="button" [disabled]="selectedIds.size!==2" (click)="compare()">Comparer les exécutions</button>
      <button type="button" *ngIf="selectedIds.size" (click)="clearSelection('Sélection effacée.')">Effacer la sélection</button>
      <table *ngIf="items.length"><thead><tr><th>Comparer</th><th>Statut</th><th>Version</th><th>Environnement</th><th>Dates</th><th>Durée</th><th></th></tr></thead>
        <tbody><tr *ngFor="let e of items"><td><input type="checkbox" [checked]="selectedIds.has(e.id)" (change)="toggleComparison(e.id,$any($event.target).checked)" [attr.aria-label]="'Sélectionner '+e.id"></td>
          <td>{{e.status}}</td><td>{{e.scenarioVersionId}}</td><td>{{e.environmentId}}</td><td>{{e.queuedAt}}</td><td>{{duration(e)}}</td>
          <td><a [routerLink]="['/execution-history',e.id]" [queryParams]="executionContext">Consulter</a> <button type="button" (click)="select(e)">Métadonnées</button></td></tr></tbody></table>
      <p *ngIf="!items.length&&!loading">Aucune exécution pour ces filtres.</p>
      <button [disabled]="page===0" (click)="load(page-1)">Précédent</button><button [disabled]="(page+1)*size>=total" (click)="load(page+1)">Suivant</button>
      <article *ngIf="selected"><h3>Détail {{selected.id}}</h3><p>Code : {{selected.exitCode ?? '—'}} — {{selected.errorMessage ?? 'Aucune erreur'}}</p><h4>Rapports persistés</h4>
        <ul><li *ngFor="let r of reports">{{r.reportType}} — {{r.byteSize}} octets — {{r.fileReference}}</li></ul></article>
    </section>
    <ng-template #empty><p *ngIf="!error">Sélectionnez un projet pour consulter son historique.</p></ng-template>
  `,
  styles: [`
    .project-context{display:flex;align-items:center;gap:10px;margin:0 0 14px;padding:12px 16px;border:1px solid #ddd;border-radius:12px;background:#fff}
    .project-context label{font-weight:650}.project-context select{width:min(360px,100%);padding:8px;border:1px solid #ccc;border-radius:8px}
    form{display:flex;gap:8px;flex-wrap:wrap}input,form select{max-width:220px}table{width:100%;margin:16px 0;border-collapse:collapse}th,td{padding:8px;border-bottom:1px solid #ddd;text-align:left}.error{color:#a00}.notice{color:#555}
    @media(max-width:600px){.project-context{align-items:stretch;flex-direction:column}.project-context select{width:100%;max-width:none}}
  `]
})
export class ExecutionHistoryComponent implements OnDestroy {
  private readonly context = inject(ProjectContextService);
  private readonly api = inject(RobotExecutionHistoryService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly destroy$ = new Subject<void>();
  private loadGeneration = 0;
  private reportGeneration = 0;
  private requestedProjectId?: string;
  private returnScenarioId?: string;
  private returnVersionId?: string;
  projects: TestProject[] = this.context.projects$.value;
  project?: TestProject;
  items: PersistedRobotExecution[] = [];
  reports: PersistedExecutionReport[] = [];
  selected?: PersistedRobotExecution;
  error = '';
  selectionNotice = '';
  loading = false;
  page = 0;
  size = 25;
  total = 0;
  comparisonSelection = new ExecutionComparisonSelection();
  selectedIds = this.comparisonSelection.ids;
  statuses = ['STARTING', 'QUEUED', 'RUNNING', 'PASSED', 'FAILED', 'ERROR', 'TIMED_OUT', 'UNKNOWN'];
  filters: ExecutionHistoryFilters = { sort: 'queuedAt,desc' };

  constructor() {
    this.route.queryParamMap.pipe(takeUntil(this.destroy$)).subscribe(params => {
      this.requestedProjectId = params.get('projectId') ?? undefined;
      this.returnScenarioId = params.get('scenarioId') ?? undefined;
      this.returnVersionId = params.get('versionId') ?? undefined;
      this.selectLinkedProject();
      if (!this.requestedProjectId && this.context.project$.value) this.setProject(this.context.project$.value);
    });
    this.context.projects$.pipe(takeUntil(this.destroy$)).subscribe(projects => {
      this.projects = projects;
      this.selectLinkedProject();
    });
    this.context.project$.pipe(takeUntil(this.destroy$)).subscribe(project => {
      if (this.requestedProjectId && project?.id !== this.requestedProjectId) {
        this.setProject(undefined);
        return;
      }
      this.setProject(project);
    });
  }

  get executionContext(): Record<string, string> {
    return { projectId: this.project?.id ?? '', ...(this.returnScenarioId ? { scenarioId: this.returnScenarioId } : {}),
      ...(this.returnVersionId ? { versionId: this.returnVersionId } : {}) };
  }

  changeProject(id: string): void {
    const project = this.projects.find(item => item.id === id);
    if (project?.id === this.project?.id && project?.id === this.requestedProjectId) return;
    this.requestedProjectId = project?.id;
    this.context.selectProject(project);
    void this.router.navigate([], { relativeTo: this.route, queryParams: {
      projectId: project?.id ?? null, scenarioId: null, versionId: null
    }, queryParamsHandling: 'merge', replaceUrl: true });
  }

  applyFilters(): void { this.clearSelection('Sélection effacée après changement de filtres.'); this.load(0); }

  load(page: number): void {
    const project = this.project;
    if (!project || (this.requestedProjectId && this.requestedProjectId !== project.id)) return;
    const generation = ++this.loadGeneration;
    this.loading = true; this.error = '';
    this.api.history(project.id, { ...this.filters, page, size: this.size, from: this.iso(this.filters.from), to: this.iso(this.filters.to) })
      .pipe(takeUntil(this.destroy$)).subscribe({
        next: result => {
          if (generation !== this.loadGeneration || project.id !== this.context.project$.value?.id) return;
          this.items = result.content; this.page = result.page; this.size = result.size; this.total = result.totalElements; this.loading = false;
        },
        error: () => { if (generation === this.loadGeneration) { this.error = 'Historique indisponible ou filtres invalides.'; this.loading = false; } }
      });
  }

  toggleComparison(id: string, checked: boolean): void {
    this.selectionNotice = '';
    if (this.comparisonSelection.toggle(id, checked) === 'limit') this.selectionNotice = 'Deux exécutions au maximum peuvent être comparées.';
  }
  clearSelection(message: string): void { this.comparisonSelection.clear(); this.selectionNotice = message; }
  compare(): void {
    const pair = this.comparisonSelection.pair(); if (!pair) return;
    const [left, right] = pair;
    void this.router.navigate(['/execution-history/compare'], { queryParams: { ...this.executionContext, left, right } });
  }
  select(execution: PersistedRobotExecution): void {
    const projectId = this.project?.id; if (!projectId) return;
    const generation = ++this.reportGeneration; this.selected = execution; this.reports = [];
    this.api.reports(projectId, execution.id).pipe(takeUntil(this.destroy$)).subscribe({
      next: rows => { if (generation === this.reportGeneration && this.project?.id === projectId && this.selected?.id === execution.id) this.reports = rows; },
      error: () => { if (generation === this.reportGeneration) this.error = 'Métadonnées de rapports indisponibles.'; }
    });
  }
  duration(execution: PersistedRobotExecution): string {
    if (!execution.startedAt || !execution.finishedAt) return '—';
    return Math.max(0, new Date(execution.finishedAt).getTime() - new Date(execution.startedAt).getTime()) / 1000 + ' s';
  }

  private selectLinkedProject(): void {
    if (!this.requestedProjectId || this.context.project$.value?.id === this.requestedProjectId) return;
    const requested = this.projects.find(item => item.id === this.requestedProjectId && item.active);
    if (requested) this.context.selectProject(requested);
    else if (this.projects.length) {
      this.error = `Le projet demandé (${this.requestedProjectId}) est absent ou inaccessible.`;
      this.context.selectProject(undefined);
    }
  }

  private setProject(project: TestProject | undefined): void {
    const changed = this.project?.id !== project?.id;
    if (changed) {
      ++this.loadGeneration; ++this.reportGeneration; this.items = []; this.reports = []; this.selected = undefined;
      this.total = 0; this.page = 0; this.clearSelection(project ? 'Sélection effacée après changement de projet.' : '');
      this.filters = { ...this.filters, scenarioId: undefined, versionId: undefined, environmentId: undefined };
    }
    this.project = project;
    if (!project || (this.requestedProjectId && this.requestedProjectId !== project.id)) {
      this.loading = false;
      return;
    }
    if (changed) this.load(0);
  }

  private iso(value?: string): string | undefined { return value ? new Date(value).toISOString() : undefined; }
  ngOnDestroy(): void { ++this.loadGeneration; ++this.reportGeneration; this.destroy$.next(); this.destroy$.complete(); }
}
