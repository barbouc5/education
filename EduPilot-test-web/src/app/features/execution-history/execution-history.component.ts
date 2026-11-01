import { UiNotificationService } from '../../shared/ui/ui-notification.service';
import { HttpErrorResponse } from '@angular/common/http';
import { ExecutionHistoryStateService } from './execution-history-state.service';
import { StatusBadgeComponent } from '../../shared/ui/status-badge.component';
import { UiMessageComponent } from '../../shared/ui/ui-message.component';
import { UiStateComponent } from '../../shared/ui/ui-state.component';
import { CommonModule } from '@angular/common';
import { Component, ElementRef, OnDestroy, ViewChild, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Subject, takeUntil } from 'rxjs';
import { ExecutionHistoryFilters, PersistedExecutionReport, PersistedRobotExecution } from '../../core/models/robot-execution-history.models';
import { PersistedRobotScenarioService } from '../../core/services/persisted-robot-scenario.service';
import { TestProjectService } from '../../core/services/test-project.service';
import { TestProject } from '../../core/models/project.models';
import { ProjectContextService } from '../../core/services/project-context.service';
import { RobotExecutionHistoryService } from '../../core/services/robot-execution-history.service';
import { PageHeaderComponent } from '../../shared/ui/page-header.component';
import { ExecutionComparisonSelection } from '../execution-comparison/execution-comparison.ui';
import { FrenchDatePipe } from '../../shared/ui/french-date.pipe';

@Component({
  selector: 'app-execution-history', standalone: true,
  imports: [ CommonModule, FormsModule, RouterLink, PageHeaderComponent, FrenchDatePipe, StatusBadgeComponent, UiMessageComponent, UiStateComponent],
  template: `
    <app-page-header [compact]="true" eyebrow="Exécutions" title="Historique des exécutions"
      subtitle="Consultation lecture seule, isolée par projet."></app-page-header>
    <details #filterDisclosure class="workflow-disclosure history-filters" [open]="filtersOpen" (toggle)="filtersOpen = $any($event.target).open">
      <summary aria-controls="history-filter-fields">
        <svg class="filter-icon" aria-hidden="true" viewBox="0 0 24 24"><path d="M3 6h7m4 0h7M3 12h3m4 0h11M3 18h11m4 0h3M10 3v6M6 9v6m8 0v6" /></svg>
        <span class="filter-heading"><span class="disclosure-title">Filtres de recherche</span>
          <span *ngIf="linkedContext" class="context-badge">Contexte transmis</span></span>
        <span class="filter-summary" aria-live="polite">
          <span *ngIf="!project">Aucun filtre sélectionné</span>
          <ng-container *ngIf="project">
            <span>{{projectFilterActive ? 'Projet' : 'Contexte de travail'}} : {{project.name}}</span>
            <span *ngIf="!hasAdditionalFilters">Aucun filtre supplémentaire</span>
            <span *ngIf="appliedFilters.scenarioId">Scénario : {{scenarioLabel}}</span>
            <span *ngIf="appliedFilters.versionId">Version : {{versionLabel}}</span>
            <span *ngIf="appliedFilters.environmentId">Environnement : {{environmentLabel}}</span>
            <span *ngIf="appliedFilters.status">Statut : {{appliedFilters.status}}</span>
            <span *ngIf="appliedFilters.from">Depuis : {{appliedFilters.from | frenchDate}}</span>
            <span *ngIf="appliedFilters.to">Jusqu’au : {{appliedFilters.to | frenchDate}}</span>
            <span *ngIf="appliedFilters.sort && appliedFilters.sort !== 'queuedAt,desc'">Ordre : {{sortLabel}}</span>
          </ng-container>
        </span>
      </summary>
      <form id="history-filter-fields" class="disclosure-content ui-filters" (ngSubmit)="applyFilters()" aria-label="Filtres des exécutions">
        <label class="ui-field" for="history-project">Projet de travail
          <select id="history-project" [ngModel]="project?.id ?? ''" [ngModelOptions]="{standalone: true}" (ngModelChange)="changeProject($event)">
            <option value="">Sélectionner un projet</option>
            <option *ngFor="let option of projects" [value]="option.id">{{ option.name }}{{ option.active ? '' : ' · inactif' }}</option>
          </select>
        </label>
        <label class="ui-field">Scénario<input name="scenario" [(ngModel)]="filters.scenarioId" placeholder="Identifiant du scénario" [disabled]="!project" (ngModelChange)="filters.versionId = undefined"></label>
        <label class="ui-field">Version<input name="version" [(ngModel)]="filters.versionId" placeholder="Identifiant de la version" [disabled]="!project || !filters.scenarioId"></label>
        <label class="ui-field">Environnement facultatif<input name="environment" [(ngModel)]="filters.environmentId" placeholder="Tous les environnements" [disabled]="!project"></label>
        <label class="ui-field">Statut d’exécution<select name="status" [(ngModel)]="filters.status" [disabled]="!project"><option value="">Tous statuts</option><option *ngFor="let s of statuses">{{s}}</option></select></label>
        <label class="ui-field">Date de début<input name="from" type="datetime-local" [(ngModel)]="filters.from" [disabled]="!project"></label>
        <label class="ui-field">Date de fin<input name="to" type="datetime-local" [(ngModel)]="filters.to" [disabled]="!project"></label>
        <label class="ui-field">Ordre d’affichage<select name="sort" [(ngModel)]="filters.sort" [disabled]="!project"><option value="queuedAt,desc">Mise en file récente</option><option value="finishedAt,desc">Fin récente</option><option value="status,asc">Statut</option></select></label>
        <app-ui-message tone="danger" *ngIf="filterError">{{filterError}}</app-ui-message>
        <div class="filter-actions ui-toolbar"><button class="primary-button" type="submit" [disabled]="!project">Appliquer les filtres</button>
          <button class="secondary-button" type="button" (click)="resetFilters()">Réinitialiser</button></div>
      </form>
    </details>
    <app-ui-message tone="danger" *ngIf="error && !loadFailed">{{error}}</app-ui-message>
    <section class="results-section" aria-labelledby="history-results-title">
      <header class="results-heading"><h2 id="history-results-title">Résultats des exécutions</h2>
        <p class="results-count" *ngIf="project && !loading && !loadFailed">{{total}} exécution(s) · {{selectedIds.size}} sélectionnée(s) pour comparaison</p>
      </header>
    <ng-container *ngIf="project;else empty">
      <app-ui-state *ngIf="loading" kind="loading" title="Chargement de l’historique…" />
      <section *ngIf="loadFailed" class="ui-panel" role="alert" aria-label="Échec de lecture de l’historique">
        <h3>Historique indisponible</h3><p>{{error}}</p>
        <button type="button" class="secondary-button" (click)="load(page)">Réessayer la lecture</button>
      </section>
      <button class="secondary-button" type="button" [disabled]="selectedIds.size!==2" (click)="compare()">Comparer les exécutions</button>
      <button class="secondary-button" type="button" *ngIf="selectedIds.size" (click)="clearSelection('Sélection effacée.')">Effacer la sélection</button>
      <div class="ui-table-scroll" *ngIf="items.length" role="region" aria-label="Exécutions persistées" tabindex="0"><table><thead><tr><th>Comparer</th><th>Statut</th><th>Version</th><th>Environnement</th><th>Dates</th><th>Durée</th><th scope="col">Actions</th></tr></thead>
        <tbody><tr *ngFor="let e of items"><td><input type="checkbox" [checked]="selectedIds.has(e.id)" (change)="toggleComparison(e.id,$any($event.target).checked)" [attr.aria-label]="'Sélectionner '+e.id"></td>
          <td><app-status-badge [status]="e.status" /></td><td>{{e.scenarioVersionId}}</td><td>{{e.environmentId}}</td><td>{{e.queuedAt | frenchDate}}</td><td>{{duration(e)}}</td>
          <td class="actions-cell"><div class="row-actions">
            <a class="ghost-button" [routerLink]="['/execution-history',e.id]" [queryParams]="executionContext" [attr.aria-label]="'Consulter le détail de l’exécution '+e.id">
              <svg aria-hidden="true" viewBox="0 0 24 24"><path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12Z"/><circle cx="12" cy="12" r="3"/></svg><span>Consulter</span>
            </a>
            <button class="ghost-button" type="button" (click)="select(e)" [attr.aria-label]="'Afficher les métadonnées de l’exécution '+e.id">
              <svg aria-hidden="true" viewBox="0 0 24 24"><circle cx="12" cy="12" r="9"/><path d="M12 11v6M12 7v1"/></svg><span>Métadonnées</span>
            </button>
          </div></td></tr></tbody></table></div>
      <app-ui-state *ngIf="!items.length&&!loading&&!error" title="Aucune exécution pour ces filtres">Adaptez les filtres ou consultez une autre version.</app-ui-state>
      <button class="secondary-button" [disabled]="loading || loadFailed || page===0" (click)="load(page-1)">Précédent</button><button class="secondary-button" [disabled]="loading || loadFailed || (page+1)*size>=total" (click)="load(page+1)">Suivant</button>
      <article class="ui-panel" *ngIf="selected"><h3>Détail {{selected.id}}</h3><p>Code : {{selected.exitCode ?? '—'}} — {{selected.errorMessage ?? 'Aucune erreur'}}</p><h4>Rapports persistés</h4>
        <app-ui-message tone="danger" *ngIf="reportError">{{reportError}}</app-ui-message>
        <button type="button" class="secondary-button" *ngIf="reportError" (click)="select(selected!)">Réessayer les métadonnées</button>
        <ul><li *ngFor="let r of reports">{{r.reportType}} — {{r.byteSize}} octets — {{r.fileReference}}</li></ul></article>
    </ng-container>
    <ng-template #empty><app-ui-state *ngIf="!error" title="Sélectionnez un projet">Son historique sera chargé depuis le serveur.</app-ui-state></ng-template>
    </section>
  `,
  styles: [`
    :host{display:grid;gap:10px;min-width:0}
    .history-filters>summary{display:grid;grid-template-columns:24px minmax(0,1fr) 20px;gap:12px;padding:20px;list-style:none}
    .history-filters:not([open])>summary{padding-block:12px;row-gap:8px}
    .history-filters:not([open]) .filter-heading{gap:4px}
    .results-heading{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:8px 16px;margin-bottom:8px}
    .results-heading h2{margin:0;font-size:18px;line-height:1.35}
    .results-count{margin:0 0 0 auto;max-width:100%;font-size:13px;line-height:1.5;text-align:right;color:var(--color-text-secondary)}
    .history-filters>summary::after{grid-column:3;grid-row:1;align-self:center}
    .filter-icon{grid-column:1;grid-row:1;width:24px;height:24px;color:var(--color-text-secondary);fill:none;stroke:currentColor;stroke-width:1.5}
    .filter-heading{grid-column:2;grid-row:1;display:grid;justify-items:start;gap:8px}
    .disclosure-title{font-size:20px}.context-badge{background:#e3efff;color:#245bc1;border-radius:999px;padding:3px 10px;font-size:12px}
    .filter-summary{grid-column:1/-1;display:flex;flex-wrap:wrap;gap:6px 12px;color:var(--color-text-secondary);font-size:14px;font-weight:400;line-height:1.6;overflow-wrap:anywhere}
    .history-filters app-ui-message{grid-column:1/-1}
    .filter-summary>span+span::before{content:'·';margin-right:12px}.filter-actions{grid-column:1/-1}
    .actions-cell{vertical-align:middle;width:1%}.row-actions{display:flex;align-items:center;gap:10px}.row-actions .ghost-button{margin:0;flex:none}
    table{min-width:820px}td:nth-child(3),td:nth-child(4){max-width:230px}article{margin-top:18px}button{margin:4px 8px 4px 0}
    @media(max-width:600px){.results-count{flex-basis:100%;margin-left:0;text-align:left}.row-actions{flex-direction:column;align-items:flex-start;gap:8px}.history-filters>summary{padding:16px;gap:10px}.disclosure-title{font-size:18px}.filter-summary{font-size:13px}.filter-actions button{flex:1}}

  `]
})
export class ExecutionHistoryComponent implements OnDestroy {
  private readonly notifications = inject(UiNotificationService);
  private readonly context = inject(ProjectContextService);
  private readonly session = inject(ExecutionHistoryStateService);
  private readonly api = inject(RobotExecutionHistoryService);
  private readonly scenarios = inject(PersistedRobotScenarioService);
  private readonly projectApi = inject(TestProjectService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly destroy$ = new Subject<void>();
  @ViewChild('filterDisclosure') private disclosure?: ElementRef<HTMLDetailsElement>;
  private labelGeneration = 0;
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
  filterError = '';
  loadFailed = false;
  reportError = '';
  selectionNotice = '';
  loading = false;
  page = 0;
  size = 25;
  total = 0;
  comparisonSelection = new ExecutionComparisonSelection();
  selectedIds = this.comparisonSelection.ids;
  statuses = ['STARTING', 'QUEUED', 'RUNNING', 'PASSED', 'FAILED', 'ERROR', 'TIMED_OUT', 'UNKNOWN'];
  filters: ExecutionHistoryFilters = { sort: 'queuedAt,desc' };
  appliedFilters: ExecutionHistoryFilters = { sort: 'queuedAt,desc' };
  filtersOpen = false;
  linkedContext = false;
  projectFilterActive = false;
  scenarioLabel = 'Chargement…';
  versionLabel = 'Chargement…';
  environmentLabel = 'Chargement…';
  get hasAdditionalFilters(): boolean {
    const f = this.appliedFilters;
    return !!(f.scenarioId || f.versionId || f.environmentId || f.status || f.from || f.to || f.sort && f.sort !== 'queuedAt,desc');
  }
  get sortLabel(): string { return this.appliedFilters.sort === 'finishedAt,desc' ? 'Fin récente' : 'Statut'; }

  constructor() {
    this.notifications.show('info', 'La consultation globale multi-projets n’est pas disponible avec l’API actuelle. Les résultats sont limités au projet de travail.');
    this.route.queryParamMap.pipe(takeUntil(this.destroy$)).subscribe(params => {
      this.requestedProjectId = params.get('projectId') ?? undefined;
      this.returnScenarioId = params.get('scenarioId') ?? undefined;
      this.returnVersionId = params.get('versionId') ?? undefined;
      this.linkedContext = !!(this.requestedProjectId && (this.returnScenarioId || this.returnVersionId));
      if (!this.requestedProjectId) {
        this.restoreContext();
        return;
      }
      this.projectFilterActive = true;
      this.selectLinkedProject();
      const project = this.context.project$.value;
      if (project && project.id === this.requestedProjectId) {
        const changed = this.project?.id !== project.id;
        this.setProject(project);
        if (!changed && (this.appliedFilters.scenarioId !== this.returnScenarioId || this.appliedFilters.versionId !== this.returnVersionId)) {
          this.filters = { ...this.filters, scenarioId: this.returnScenarioId, versionId: this.returnVersionId };
          this.commitFilters();
        }
      }
    });
    this.context.projects$.pipe(takeUntil(this.destroy$)).subscribe(projects => {
      this.projects = projects;
      if (this.requestedProjectId) this.selectLinkedProject();
      else this.restoreContext();
    });
    this.context.project$.pipe(takeUntil(this.destroy$)).subscribe(project => {
      if (this.requestedProjectId && project?.id !== this.requestedProjectId) {
        this.setProject(undefined);
        return;
      }
      if (this.project?.id === project?.id) return;
      if (!this.requestedProjectId) this.projectFilterActive = false;
      this.setProject(project);
    });
  }

  private restoreContext(): void {
    const selected = this.projects.find(item => item.id === this.context.project$.value?.id && item.active)
      ?? this.projects.find(item => item.active);
    if (!selected) { this.setProject(undefined); return; }
    const state = this.session.restore(selected.id);
    this.projectFilterActive = state?.projectFilterActive ?? false;
    if (this.context.project$.value?.id !== selected.id) this.context.selectProject(selected);
    // A synchronous context emission may already have loaded this project.
    if (this.project?.id !== selected.id) this.setProject(selected);
  }

  get executionContext(): Record<string, string> {
    return { projectId: this.project?.id ?? '', ...(this.appliedFilters.scenarioId ? { scenarioId: this.appliedFilters.scenarioId } : {}),
      ...(this.appliedFilters.versionId ? { versionId: this.appliedFilters.versionId } : {}) };
  }

  changeProject(id: string): void {
    const project = this.projects.find(item => item.id === id);
    if (project?.id === this.project?.id) return;
    this.linkedContext = false;
    this.projectFilterActive = !!project;
    this.requestedProjectId = project?.id;
    this.returnScenarioId = undefined;
    this.returnVersionId = undefined;
    this.context.selectProject(project);
    void this.router.navigate([], { relativeTo: this.route, queryParams: {
      projectId: project?.id ?? null, scenarioId: null, versionId: null
    }, queryParamsHandling: 'merge', replaceUrl: true });
  }

  applyFilters(): void {
    if (!this.project) return;
    if ((this.filters.from && !Number.isFinite(Date.parse(this.filters.from))) || (this.filters.to && !Number.isFinite(Date.parse(this.filters.to)))
      || (this.filters.from && this.filters.to && Date.parse(this.filters.from) > Date.parse(this.filters.to))) {
      this.filterError = 'Vérifiez les dates : la date de début doit précéder la date de fin.';
      return;
    }
    this.filterError = '';
    this.commitFilters();
    this.closeFilters();
    void this.router.navigate([], { relativeTo: this.route, queryParams: {
      projectId: this.projectFilterActive ? this.project.id : null, scenarioId: this.appliedFilters.scenarioId || null, versionId: this.appliedFilters.versionId || null
    }, queryParamsHandling: 'merge', replaceUrl: true });
  }

  resetFilters(): void {
    this.requestedProjectId = undefined;
    this.returnScenarioId = undefined; this.returnVersionId = undefined; this.linkedContext = false;
    this.projectFilterActive = false;
    this.filters = { sort: 'queuedAt,desc' };
    this.error = ''; this.filterError = ''; this.commitFilters(); this.closeFilters();
    void this.router.navigate([], { relativeTo: this.route, queryParams: { projectId: null, scenarioId: null, versionId: null },
      queryParamsHandling: 'merge', replaceUrl: true });
  }

  private closeFilters(): void {
    this.filtersOpen = false;
    this.disclosure?.nativeElement.querySelector('summary')?.focus();
  }

  private commitFilters(): void {
    this.appliedFilters = { ...this.filters, scenarioId: this.filters.scenarioId?.trim() || undefined,
      versionId: this.filters.versionId?.trim() || undefined, environmentId: this.filters.environmentId?.trim() || undefined };
    this.items = []; this.reports = []; this.reportError = ''; this.selected = undefined; this.total = 0; ++this.reportGeneration;
    this.clearSelection(''); this.remember(); this.resolveLabels(); this.load(0);
  }

  private remember(): void {
    if (this.project) this.session.remember({ projectId: this.project.id,
      projectFilterActive: this.projectFilterActive, filters: this.appliedFilters });
  }

  private resolveLabels(): void {
    const projectId = this.project?.id, { scenarioId, versionId, environmentId } = this.appliedFilters;
    const generation = ++this.labelGeneration;
    this.scenarioLabel = this.versionLabel = this.environmentLabel = 'Chargement…';
    if (!projectId) return;
    if (scenarioId) this.scenarios.get(projectId, scenarioId).pipe(takeUntil(this.destroy$)).subscribe({
      next: value => { if (generation === this.labelGeneration) this.scenarioLabel = value.id === scenarioId && value.projectId === projectId ? value.businessName : 'Libellé indisponible'; },
      error: () => { if (generation === this.labelGeneration) this.scenarioLabel = 'Libellé indisponible'; }
    });
    if (scenarioId && versionId) this.scenarios.version(projectId, scenarioId, versionId).pipe(takeUntil(this.destroy$)).subscribe({
      next: value => { if (generation === this.labelGeneration) this.versionLabel = value.id === versionId && value.projectId === projectId && value.scenarioId === scenarioId ? `V${value.versionNumber}` : 'Libellé indisponible'; },
      error: () => { if (generation === this.labelGeneration) this.versionLabel = 'Libellé indisponible'; }
    });
    else if (versionId) this.versionLabel = 'Libellé indisponible';
    if (environmentId) this.projectApi.listEnvironments(projectId).pipe(takeUntil(this.destroy$)).subscribe({
      next: values => { if (generation === this.labelGeneration) this.environmentLabel = values.find(value => value.id === environmentId && value.projectId === projectId)?.name ?? 'Libellé indisponible'; },
      error: () => { if (generation === this.labelGeneration) this.environmentLabel = 'Libellé indisponible'; }
    });
  }

  load(page: number): void {
    const project = this.project;
    if (!project || (this.requestedProjectId && this.requestedProjectId !== project.id)) return;
    const generation = ++this.loadGeneration;
    this.loading = true; this.error = ''; this.loadFailed = false;
    this.page = page;
    this.api.history(project.id, { ...this.appliedFilters, page, size: this.size, from: this.iso(this.appliedFilters.from), to: this.iso(this.appliedFilters.to) })
      .pipe(takeUntil(this.destroy$)).subscribe({
        next: result => {
          if (generation !== this.loadGeneration || project.id !== this.context.project$.value?.id) return;
          this.items = result.content; this.page = result.page; this.size = result.size; this.total = result.totalElements; this.loading = false;
        },
        error: (error: HttpErrorResponse) => {
          if (generation !== this.loadGeneration || project.id !== this.context.project$.value?.id) return;
          this.error = this.historyErrorMessage(error);
          this.items = []; this.total = 0; this.reports = []; this.selected = undefined;
          this.reportError = ''; ++this.reportGeneration; this.clearSelection('');
          this.loading = false; this.loadFailed = true;
          this.notifications.show('error', this.error, { title: 'Lecture de l’historique impossible' });
        }
      });
  }

  toggleComparison(id: string, checked: boolean): void {
    this.selectionNotice = '';
    if (this.comparisonSelection.toggle(id, checked) === 'limit') {
      this.selectionNotice = 'Deux exécutions au maximum peuvent être comparées.';
      this.notifications.show('warning', this.selectionNotice);
    }
  }
  clearSelection(message: string): void {
    this.comparisonSelection.clear(); this.selectionNotice = message;
    if (message) this.notifications.show('info', message);
  }
  compare(): void {
    const pair = this.comparisonSelection.pair(); if (!pair) return;
    const [left, right] = pair;
    void this.router.navigate(['/execution-history/compare'], { queryParams: { ...this.executionContext, left, right } });
  }
  select(execution: PersistedRobotExecution): void {
    const projectId = this.project?.id; if (!projectId) return;
    const generation = ++this.reportGeneration; this.selected = execution; this.reports = []; this.reportError = '';
    this.api.reports(projectId, execution.id).pipe(takeUntil(this.destroy$)).subscribe({
      next: rows => { if (generation === this.reportGeneration && this.project?.id === projectId && this.selected?.id === execution.id) this.reports = rows; },
      error: () => { if (generation === this.reportGeneration && this.project?.id === projectId) {
        this.reportError = 'Métadonnées de rapports indisponibles.';
        this.notifications.show('error', this.reportError);
      } }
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
      this.context.selectProject(undefined);
      this.error = 'Le projet demandé est absent ou inaccessible.';
    }
  }

  private setProject(project: TestProject | undefined): void {
    if (project && !this.projects.some(item => item.id === project?.id)) project = undefined;
    const changed = this.project?.id !== project?.id;
    if (changed) {
      ++this.labelGeneration; ++this.loadGeneration; ++this.reportGeneration; this.items = []; this.reports = []; this.reportError = ''; this.selected = undefined;
      this.error = ''; this.filterError = ''; this.loadFailed = false;
      this.total = 0; this.page = 0;
      if (this.project) this.clearSelection(project ? 'Sélection effacée après changement de projet.' : '');
      const linked = project && (!this.requestedProjectId || this.requestedProjectId === project.id);
      const remembered = project && !this.requestedProjectId ? this.session.restore(project.id) : undefined;
      this.filters = remembered ? { ...remembered.filters } : { sort: 'queuedAt,desc', scenarioId: linked ? this.returnScenarioId : undefined,
        versionId: linked ? this.returnVersionId : undefined };
      if (remembered) this.projectFilterActive = remembered.projectFilterActive;
      this.appliedFilters = { ...this.filters };
    }
    this.project = project;
    if (changed) this.resolveLabels();
    if (!project || (this.requestedProjectId && this.requestedProjectId !== project.id)) {
      this.loading = false;
      return;
    }
    if (changed) { this.remember(); this.load(0); }
  }

  private historyErrorMessage(error: HttpErrorResponse): string {
    const code = typeof error.error?.code === 'string' && /^[A-Z][A-Z0-9_]{0,79}$/.test(error.error.code)
      ? ` · ${error.error.code}` : '';
    const details = error.status ? ` (HTTP ${error.status}${code})` : '';
    if (error.status === 401) return `L’identité utilisée n’est pas reconnue par le serveur.${details}`;
    if (error.status === 403) return `Accès à l’historique de ce projet refusé par le serveur.${details}`;
    if (error.status === 400) return `Les paramètres de recherche sont refusés. Vérifiez les filtres.${details}`;
    if (error.status === 404) return `Le projet ou la route d’historique est introuvable.${details}`;
    if (!error.status) return 'Impossible de joindre le serveur pour consulter l’historique. Vérifiez la connexion.';
    return `La lecture de l’historique a échoué. Réessayez ou consultez les journaux du serveur.${details}`;
  }

  private iso(value?: string): string | undefined { return value ? new Date(value).toISOString() : undefined; }
  ngOnDestroy(): void { ++this.labelGeneration; ++this.loadGeneration; ++this.reportGeneration; this.destroy$.next(); this.destroy$.complete(); }
}
