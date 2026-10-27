import { CommonModule } from '@angular/common';
import { Component, inject, OnDestroy, OnInit, ViewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { Subject, takeUntil } from 'rxjs';
import { ProjectContextService } from '../../core/services/project-context.service';
import { RobotCatalogEligibility } from '../../core/models/robot-catalog.models';
import { PersistedRobotScenarioVersionSummary } from '../../core/models/persisted-robot-scenario.models';
import { ScenarioPreparationAudits } from '../../core/models/robot-scenario-workflow.models';
import { VersionedExecutionReport } from '../../core/models/versioned-robot-execution.models';
import { TestProject } from '../../core/models/project.models';
import { DraftFromPreviewReceipt } from '../../core/models/robot-scenario-workflow.models';
import { ScenarioWorkflowAction } from './scenario-workflow-center.models';
import { ScenarioWorkbenchComponent } from '../scenario-workbench/scenario-workbench.component';
import { DeterministicScenarioFormComponent } from '../scenario-workbench/deterministic-scenario-form.component';
import { ScenarioWorkflowCenterService } from './scenario-workflow-center.service';
import {
  ScenarioWorkflowDetails, ScenarioWorkflowEvidence, ScenarioWorkflowFilter, ScenarioWorkflowItem,
  ScenarioWorkflowStep, WorkflowRead, WorkflowStepState
} from './scenario-workflow-center.models';
import { ScenarioWorkflowCardComponent } from './scenario-workflow-card.component';

@Component({
  selector: 'app-scenario-workflow-center', standalone: true,
  imports: [CommonModule, FormsModule, ScenarioWorkflowCardComponent, ScenarioWorkbenchComponent, DeterministicScenarioFormComponent],
  template: `
    <main class="workflow-center">
      <header class="center-header">
        <div><h1>Scénarios</h1><p>Conception, certification et exécution</p></div>
        <div class="header-actions">
          <label class="project-picker">Projet
            <select aria-label="Projet des scénarios" name="scenario-project" [ngModel]="project?.id ?? ''"
              (ngModelChange)="changeProject($event)">
              <option value="">Sélectionner un projet</option>
              <option *ngFor="let option of projects" [value]="option.id">{{ option.name }}{{ option.active ? '' : ' · inactif' }}</option>
            </select>
          </label>
          <button class="new-button" type="button" (click)="toggleNewScenario()" [disabled]="!project?.active"
            [attr.aria-expanded]="creationCardOpen">＋ Nouveau scénario</button>
        </div>
      </header>

      <section *ngIf="creationCardCreated" class="new-scenario-card" aria-label="Nouveau scénario">
        <button type="button" class="new-scenario-toggle" (click)="creationCardOpen = !creationCardOpen"
          [attr.aria-expanded]="creationCardOpen" aria-controls="new-scenario-content workbench-form-content">
          <span class="new-scenario-chevron" aria-hidden="true">{{ creationCardOpen ? '⌄' : '›' }}</span>
          <span class="new-scenario-heading"><strong>Nouveau scénario</strong><span>{{ creationSummary }}</span></span>
          <span class="disclosure-status" [attr.data-tone]="creationStateTone">{{ creationStateLabel }}</span>
        </button>
        <div id="new-scenario-content" class="new-scenario-content" [hidden]="!creationCardOpen">
          <div class="mode-options" role="group" aria-label="Choisir un mode de création">
            <button type="button" [class.selected]="creationMode === 'AI'" [attr.aria-pressed]="creationMode === 'AI'"
              [disabled]="creationModeLocked" (click)="creationMode = 'AI'"><strong>Génération avec IA</strong><span>Comprendre, mapper et prévisualiser votre besoin métier.</span></button>
            <button type="button" [class.selected]="creationMode === 'DETERMINISTIC'" [attr.aria-pressed]="creationMode === 'DETERMINISTIC'"
              [disabled]="creationModeLocked" (click)="creationMode = 'DETERMINISTIC'">
              <strong>Génération structurée sans IA</strong><span>Composer les étapes avec les actions autorisées du projet.</span>
            </button>
          </div>
        </div>
        <app-scenario-workbench *ngIf="creationMode === 'AI'" [embedded]="true" [creationFormOpen]="creationCardOpen"
          (draftCreated)="onDraftCreated($event)" />
        <app-deterministic-scenario-form *ngIf="creationMode === 'DETERMINISTIC'" [project]="project"
          (draftCreated)="onDraftCreated($event)" />
      </section>

      <nav class="filters" aria-label="Filtrer les scénarios">
        <button *ngFor="let filter of filters" type="button" [class.active]="selectedFilter === filter.id"
          [disabled]="filter.disabled" [attr.title]="filter.hint || null" (click)="selectedFilter = filter.id">
          {{ filter.label }} <span>{{ filter.count === null ? '—' : filter.count }}</span>
        </button>
      </nav>

      <section class="scenario-section" aria-labelledby="project-scenarios-title">
        <div class="section-heading"><h2 id="project-scenarios-title">Scénarios du projet</h2>
          <span *ngIf="project">{{ project.name }}</span></div>
        <p *ngIf="!project?.active" class="message">Sélectionnez un projet actif pour consulter ses scénarios.</p>
        <p *ngIf="loading" class="message" role="status">Chargement des scénarios, versions et exécutions…</p>
        <p *ngIf="error" class="message error" role="alert">{{ error }}</p>
        <p *ngIf="project && !loading && !error && !items.length" class="message">Aucun scénario enregistré pour ce projet.</p>
        <div class="scenario-list" *ngIf="!loading && !error">
          <app-scenario-workflow-card *ngFor="let item of visibleItems; trackBy: trackScenario"
            [item]="item" [expanded]="expandedId === item.scenario.id"
            [details]="detailsByScenario[item.scenario.id]" [detailsLoading]="detailsLoading.has(item.scenario.id)"
            [selectedVersionId]="selectedVersionByScenario[item.scenario.id]"
            (toggle)="toggle(item)" (action)="openWorkflowAction(item, $event)"
            (selectVersion)="selectVersion(item, $event)" (versionRead)="onWorkspaceVersion($event)" />
        </div>
        <p *ngIf="!loading && !error && items.length && !visibleItems.length" class="message">Aucun scénario ne correspond à ce filtre.</p>
        <p *ngIf="linkDiagnostic" class="message error" role="alert">{{ linkDiagnostic }}</p>
      </section>
      <p class="data-note">Les états « inconnus » signalent des preuves que les API actuelles ne fournissent pas. Aucun statut n’est déduit d’un résultat d’exécution seul.</p>
    </main>
  `,
  styles: [`
    :host{display:block}.workflow-center{max-width:1120px;margin:0 auto;padding:24px;border:1px solid #e1e1e1;border-radius:22px;background:#fff}
    .center-header{display:flex;align-items:flex-start;justify-content:space-between;gap:18px;padding:0 0 20px;border-bottom:1px solid #e9e9e9}
    .header-actions{display:flex;align-items:end;justify-content:flex-end;gap:12px;flex-wrap:wrap}.project-picker{display:grid;gap:5px;color:#555;font-size:12px;font-weight:650}.project-picker select{min-width:190px;max-width:280px;min-height:40px;padding:0 12px;border:1px solid #d4d4d4;border-radius:10px;background:#fff;color:#222;font:inherit;font-size:14px}
    h1{margin:0;font-size:22px;font-weight:650;letter-spacing:-.02em}.center-header p{margin:6px 0 0;color:#646464;font-size:14px}
    .new-button{border:0;border-radius:999px;background:#111;color:#fff;padding:10px 19px;font:inherit;font-weight:650;cursor:pointer;white-space:nowrap}
    .new-button:hover:not(:disabled){background:#303030}.new-button:disabled{cursor:not-allowed;opacity:.5}.new-button:focus-visible,.filters button:focus-visible,.mode-options button:focus-visible,.project-picker select:focus-visible{outline:2px solid #111;outline-offset:3px}
    .filters{display:flex;gap:9px;flex-wrap:wrap;padding:17px 0 21px;border-bottom:1px solid #e9e9e9}
    .filters button{display:inline-flex;align-items:center;gap:8px;border:1px solid #d6d6d6;border-radius:999px;background:#fff;color:#555;padding:6px 13px;font:inherit;font-size:14px;cursor:pointer}
    .filters button.active{border-color:#111;background:#111;color:#fff}.filters button:disabled{cursor:default;opacity:.7}
    .filters button span{font-size:12px}.scenario-section{padding-top:22px}.section-heading{display:flex;align-items:baseline;justify-content:space-between;gap:14px;margin:0 0 14px}
    .section-heading h2{margin:0;font-size:16px;font-weight:650}.section-heading span{color:#777;font-size:13px}.scenario-list{display:grid;gap:13px}
    .message{padding:12px 0;color:#626262}.message.error{color:#ad3420}.data-note{margin:18px 0 0;color:#727272;font-size:13px;line-height:1.45}
    .new-scenario-card{margin:16px 0;padding:16px;background:#fff;border:1px solid #dedede;border-radius:16px}
    .new-scenario-toggle{width:100%;display:flex;align-items:center;gap:12px;border:0;background:transparent;color:inherit;text-align:left;cursor:pointer;padding:4px}
    .new-scenario-toggle:focus-visible{outline:2px solid #111;outline-offset:4px;border-radius:8px}.new-scenario-chevron{font-size:24px;line-height:1;width:22px;text-align:center}
    .new-scenario-heading{display:grid;gap:4px;flex:1}.new-scenario-heading strong{font-size:16px}.new-scenario-heading span{font-size:13px;color:#666}
    .new-scenario-content{padding-top:16px}.new-scenario-content[hidden]{display:none!important}
    .mode-options{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px;margin-bottom:18px}.mode-options button{display:grid;gap:6px;text-align:left;border:1px solid #ddd;border-radius:13px;background:#fff;padding:15px;color:#444;cursor:pointer}
    .mode-options button.selected{border-color:#111;box-shadow:0 0 0 1px #111;background:#f8f8f8}.mode-options button.unavailable{cursor:not-allowed;opacity:.65}
    .mode-options span{font-size:13px;color:#777}
    @media(max-width:640px){.workflow-center{padding:16px;border-radius:16px}.center-header{align-items:stretch;flex-direction:column}.header-actions{justify-content:stretch}.header-actions>*{flex:1}.project-picker select{width:100%;max-width:none}.new-button{padding:9px 13px}.mode-options{grid-template-columns:1fr}}
  `]
})
export class ScenarioWorkflowCenterComponent implements OnInit, OnDestroy {
  private readonly context = inject(ProjectContextService);
  private readonly center = inject(ScenarioWorkflowCenterService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroy$ = new Subject<void>();
  private loadGeneration = 0;
  project?: TestProject;
  projects: TestProject[] = [];
  items: ScenarioWorkflowItem[] = [];
  loading = false;
  error = '';
  showCreateModes = false;
  creationCardCreated = false;
  creationCardOpen = true;
  creationMode: 'AI' | 'DETERMINISTIC' = 'AI';
  private draftToOpen?: { projectId: string; receipt: DraftFromPreviewReceipt };
  selectedFilter: ScenarioWorkflowFilter = 'ALL';
  expandedId?: string;
  detailsByScenario: Record<string, ScenarioWorkflowDetails | undefined> = {};
  detailsLoading = new Set<string>();
  selectedVersionByScenario: Record<string, string | undefined> = {};
  linkDiagnostic = '';
  private requestedScenarioId?: string;
  private requestedVersionId?: string;
  private requestedProjectId?: string;
  private workbench?: ScenarioWorkbenchComponent;
  private deterministicForm?: DeterministicScenarioFormComponent;

  @ViewChild(ScenarioWorkbenchComponent) set previewWorkbench(component: ScenarioWorkbenchComponent | undefined) {
    this.workbench = component;
  }

  @ViewChild(DeterministicScenarioFormComponent) set deterministicScenarioForm(component: DeterministicScenarioFormComponent | undefined) {
    this.deterministicForm = component;
  }

  get creationModeLocked(): boolean { return this.deterministicForm?.draftPending ?? false; }

  get creationStateLabel(): string {
    if (this.creationMode === 'DETERMINISTIC') {
      if (this.deterministicForm?.draftReceipt) return 'DRAFT créé';
      if (this.deterministicForm?.draftPending) return 'Création du DRAFT en cours';
      switch (this.deterministicForm?.previewState) {
        case 'loading': return 'Preview en cours';
        case 'ready': return 'Preview déterministe';
        case 'error': return 'Erreur';
        // Capability discovery starts while the child view is being initialized. Keep the
        // parent summary stable for that check; the child owns its loading/error status.
        default: return 'En attente';
      }
    }
    const state = this.workbench?.session.state;
    if (!state) return 'En attente';
    switch (state.kind) {
      case 'empty': return 'En attente';
      case 'loading': return 'Analyse en cours';
      case 'assembled': return 'Preview assemblée';
      case 'expired': return 'Preview expirée';
      case 'error': return state.problem.code ?? 'Erreur';
      case 'refused': return state.refusal.code;
    }
  }

  get creationStateTone(): string {
    if (this.creationMode === 'DETERMINISTIC') {
      if (this.deterministicForm?.draftReceipt || this.deterministicForm?.previewState === 'ready') return 'success';
      if (this.deterministicForm?.draftPending || this.deterministicForm?.previewState === 'loading') return 'warning';
      if (this.deterministicForm?.previewState === 'error' || this.deterministicForm?.capabilityState === 'error') return 'danger';
      return '';
    }
    const kind = this.workbench?.session.state.kind;
    return kind === 'assembled' ? 'success' : kind === 'loading' ? 'warning'
      : kind === 'error' || kind === 'refused' || kind === 'expired' ? 'danger' : '';
  }

  get creationSummary(): string {
    const mode = this.creationMode === 'AI' ? 'Preview IA' : 'Déterministe sans IA';
    return `${mode} · ${this.creationStateLabel}`;
  }

  toggleNewScenario(): void {
    if (!this.creationCardCreated) {
      this.creationCardCreated = true;
      this.showCreateModes = true;
      this.creationCardOpen = true;
      return;
    }
    this.creationCardOpen = !this.creationCardOpen;
  }

  ngOnInit(): void {
    this.route.queryParamMap.pipe(takeUntil(this.destroy$)).subscribe(params => {
      const projectId = params.get('projectId') ?? undefined;
      this.requestedProjectId = projectId;
      this.requestedScenarioId = params.get('scenarioId') ?? undefined;
      this.requestedVersionId = params.get('versionId') ?? undefined;
      const currentSelection = this.requestedScenarioId ? this.selectedVersionByScenario[this.requestedScenarioId] : undefined;
      const targetMatches = !!this.requestedScenarioId && (this.requestedVersionId
        ? currentSelection === this.requestedVersionId : currentSelection === undefined);
      if (!targetMatches) this.selectedVersionByScenario = {};
      this.linkDiagnostic = '';
      if (params.get('mode') === 'ai') {
        this.creationCardCreated = true;
        this.creationCardOpen = true;
        this.creationMode = 'AI';
      }
      if (this.requestedVersionId && !this.requestedScenarioId)
        this.linkDiagnostic = 'Lien incomplet : versionId exige scenarioId.';
      this.selectLinkedProject();
      this.applyLocationSelection();
    });
    this.context.projects$.pipe(takeUntil(this.destroy$)).subscribe(projects => {
      this.projects = projects;
      this.selectLinkedProject();
    });
    this.context.project$.pipe(takeUntil(this.destroy$)).subscribe(project => {
      this.loadGeneration++;
      if (this.requestedProjectId && project?.id !== this.requestedProjectId) {
        this.project = undefined;
        this.expandedId = undefined;
        this.detailsByScenario = {};
        this.detailsLoading = new Set<string>();
        this.selectedVersionByScenario = {};
        this.items = [];
        this.loading = false;
        this.error = '';
        this.linkDiagnostic = `Le lien vise le projet ${this.requestedProjectId}; sélectionnez ce projet pour afficher ses scénarios.`;
        return;
      }
      this.project = project;
      this.expandedId = undefined;
      this.detailsByScenario = {};
      this.detailsLoading = new Set<string>();
      this.selectedVersionByScenario = {};
      this.items = [];
      if (this.draftToOpen && this.draftToOpen.projectId !== project?.id) this.draftToOpen = undefined;
      this.error = '';
      if (project && this.requestedProjectId && project.id !== this.requestedProjectId)
        this.linkDiagnostic = `Le lien vise le projet ${this.requestedProjectId}; le projet actuellement sélectionné est ${project.id}.`;
      if (project?.active) this.load(project.id);
      else if (this.requestedProjectId) this.linkDiagnostic = `Le projet demandé (${this.requestedProjectId}) n’est pas disponible ou actif.`;
    });
  }

  changeProject(id: string): void {
    const project = this.projects.find(value => value.id === id);
    if (project?.id === this.project?.id && project?.id === this.requestedProjectId) return;
    this.requestedProjectId = project?.id;
    this.requestedScenarioId = undefined;
    this.requestedVersionId = undefined;
    this.linkDiagnostic = '';
    this.context.selectProject(project);
    void this.router.navigate([], { relativeTo: this.route, queryParams: {
      projectId: project?.id ?? null, scenarioId: null, versionId: null
    }, queryParamsHandling: 'merge', replaceUrl: true });
  }

  private selectLinkedProject(): void {
    const requested = this.requestedProjectId;
    if (!requested || this.context.project$.value?.id === requested) return;
    const project = this.context.projects$.value.find(value => value.id === requested);
    if (project?.active) this.context.selectProject(project);
    else if (this.context.projects$.value.length) {
      this.linkDiagnostic = `Le projet demandé (${requested}) est absent ou inaccessible.`;
      if (this.context.project$.value) this.context.selectProject(undefined);
    }
  }

  private applyLocationSelection(): void {
    if (this.loading || !this.items.length || !this.requestedScenarioId || this.project?.id !== (this.requestedProjectId ?? this.project?.id)) return;
    const item = this.items.find(value => value.scenario.id === this.requestedScenarioId);
    if (!item) { this.linkDiagnostic = `Le scénario demandé (${this.requestedScenarioId}) est absent ou inaccessible dans ce projet.`; return; }
    this.linkDiagnostic = '';
    this.expandedId = item.scenario.id;
    if (!this.requestedVersionId) return;
    if (item.versions === null) { this.linkDiagnostic = 'L’historique du scénario est indisponible; la version demandée n’a pas été sélectionnée.'; return; }
    const version = item.versions.find(value => value.id === this.requestedVersionId);
    if (!version) { this.linkDiagnostic = `La version demandée (${this.requestedVersionId}) est absente ou inaccessible; aucune autre version n’a été sélectionnée.`; return; }
    if (this.selectedVersionByScenario[item.scenario.id] !== version.id)
      this.openSelectedVersion(item, version.id, false);
  }

  get filters() {
    const executionComplete = this.items.every(item => item.executions !== null);
    const versionsComplete = this.items.every(item => item.versions !== null);
    const passed = executionComplete ? this.items.filter(item => this.latestStatus(item) === 'PASSED').length : null;
    const failed = executionComplete ? this.items.filter(item => ['FAILED', 'ERROR', 'TIMED_OUT'].includes(this.latestStatus(item) ?? '')).length : null;
    const drafts = versionsComplete ? this.items.filter(item => this.center.currentVersion(item)?.publicationStatus === 'DRAFT').length : null;
    return [
      { id: 'ALL' as const, label: 'Tous', count: this.items.length, disabled: false },
      { id: 'PASSED' as const, label: 'Passed', count: passed, disabled: passed === null, hint: passed === null ? 'Historique incomplet pour au moins un scénario.' : '' },
      { id: 'FAILED' as const, label: 'Failed', count: failed, disabled: failed === null, hint: failed === null ? 'Historique incomplet pour au moins un scénario.' : '' },
      { id: 'BLOCKED' as const, label: 'Bloqués', count: null, disabled: true, hint: 'Les diagnostics bloquants ne sont pas tous exposés ou persistés par le backend.' },
      { id: 'DRAFT' as const, label: 'Brouillons', count: drafts, disabled: drafts === null, hint: drafts === null ? 'Versions indisponibles pour au moins un scénario.' : '' }
    ];
  }

  get visibleItems(): ScenarioWorkflowItem[] {
    return this.items.filter(item => {
      const latest = this.latestStatus(item);
      switch (this.selectedFilter) {
        case 'PASSED': return latest === 'PASSED';
        case 'FAILED': return ['FAILED', 'ERROR', 'TIMED_OUT'].includes(latest ?? '');
        case 'DRAFT': return this.center.currentVersion(item)?.publicationStatus === 'DRAFT';
        case 'BLOCKED': return false;
        default: return true;
      }
    });
  }

  trackScenario(_index: number, item: ScenarioWorkflowItem): string { return item.scenario.id; }

  toggle(item: ScenarioWorkflowItem): void {
    if (this.expandedId === item.scenario.id) { this.expandedId = undefined; return; }
    this.expandedId = item.scenario.id;
    if (this.detailsByScenario[item.scenario.id] || !this.project) return;
    this.readDetails(item);
  }

  selectVersion(item: ScenarioWorkflowItem, versionId: string): void {
    if (!item.versions?.some(version => version.id === versionId) || item.scenario.projectId !== this.project?.id) return;
    this.linkDiagnostic = '';
    this.openSelectedVersion(item, versionId, true);
  }

  private openSelectedVersion(item: ScenarioWorkflowItem, versionId: string, updateUrl: boolean): void {
    if (!this.project || item.scenario.projectId !== this.project.id) return;
    this.expandedId = item.scenario.id;
    this.selectedVersionByScenario = { ...this.selectedVersionByScenario, [item.scenario.id]: versionId };
    if (updateUrl) void this.router.navigate([], { relativeTo: this.route, queryParams: {
      projectId: this.project.id, scenarioId: item.scenario.id, versionId
    }, queryParamsHandling: 'merge', replaceUrl: true });
  }

  onDraftCreated(receipt: DraftFromPreviewReceipt): void {
    const project = this.project;
    if (!project?.active || receipt.publicationStatus !== 'DRAFT') return;
    this.draftToOpen = { projectId: project.id, receipt };
    void this.router.navigate([], { relativeTo: this.route, queryParams: {
      projectId: project.id, scenarioId: receipt.scenarioId, versionId: receipt.versionId
    }, queryParamsHandling: 'merge', replaceUrl: true });
    this.load(project.id);
  }

  openWorkflowAction(item: ScenarioWorkflowItem, _action: ScenarioWorkflowAction): void {
    const selectedId = this.selectedVersionByScenario[item.scenario.id];
    const version = item.versions?.find(value => value.id === selectedId) ?? this.center.currentVersion(item);
    if (!this.project || !version || item.scenario.projectId !== this.project.id) return;
    this.openSelectedVersion(item, version.id, true);
  }

  onWorkspaceVersion(version: import('../../core/models/persisted-robot-scenario.models').PersistedRobotScenarioVersion): void {
    if (version.projectId !== this.project?.id) return;
    this.invalidateDetails(version.scenarioId);
    if (this.project.active) this.load(this.project.id);
  }

  private invalidateDetails(scenarioId: string): void {
    const next = { ...this.detailsByScenario };
    delete next[scenarioId];
    this.detailsByScenario = next;
  }

  private load(projectId: string): void {
    const generation = ++this.loadGeneration;
    this.loading = true;
    this.center.load(projectId).pipe(takeUntil(this.destroy$)).subscribe({
      next: items => {
        if (generation !== this.loadGeneration || projectId !== this.context.project$.value?.id) return;
        this.items = items;
        this.loading = false;
        this.applyLocationSelection();
        const createdDraft = this.draftToOpen;
        if (createdDraft?.projectId === projectId) {
          const item = items.find(value => value.scenario.id === createdDraft.receipt.scenarioId);
          const version = item?.versions?.find(value => value.id === createdDraft.receipt.versionId);
          if (item && version) this.openSelectedVersion(item, version.id, false);
          this.draftToOpen = undefined;
        }
        const expanded = this.items.find(item => item.scenario.id === this.expandedId);
        if (expanded && !this.detailsByScenario[expanded.scenario.id]) this.readDetails(expanded);
      },
      error: () => {
        if (generation !== this.loadGeneration) return;
        this.loading = false;
        this.error = 'La liste des scénarios du projet est indisponible.';
      }
    });
  }

  private readDetails(item: ScenarioWorkflowItem): void {
    if (!this.project) return;
    const projectId = this.project.id;
    this.detailsLoading = new Set(this.detailsLoading).add(item.scenario.id);
    this.center.readDetails(projectId, item).pipe(takeUntil(this.destroy$)).subscribe({
      next: evidence => {
        this.detailsLoading = without(this.detailsLoading, item.scenario.id);
        if (projectId !== this.context.project$.value?.id || this.expandedId !== item.scenario.id) return;
        this.detailsByScenario = { ...this.detailsByScenario, [item.scenario.id]: this.buildDetails(item, evidence) };
      },
      error: () => {
        if (projectId !== this.context.project$.value?.id) return;
        this.detailsLoading = without(this.detailsLoading, item.scenario.id);
      }
    });
  }

  private buildDetails(item: ScenarioWorkflowItem, evidence: ScenarioWorkflowEvidence): ScenarioWorkflowDetails {
    const version = this.center.currentVersion(item);
    const latestExecution = this.center.latestExecution(item);
    const provenance = evidence.provenance;
    const assembly = provenance?.kind === 'AVAILABLE' && provenance.value.kind === 'DETERMINISTIC'
      ? provenance.value.robotPlanAssembly : undefined;
    const assembled = assembly !== undefined;
    const audits = evidence.audits;
    const audit = audits?.kind === 'AVAILABLE' ? audits.value : undefined;
    const certificate = evidence.eligibility;
    const certificateMatches = certificate.kind === 'AVAILABLE' && !!version
      && certificate.value.configurationVersion === version.catalogConfigurationVersion;
    const reportRead = evidence.reports;
    const reports = reportRead?.kind === 'AVAILABLE' ? reportRead.value : undefined;
    const canReview = assembled && item.scenario.status === 'ACTIVE' && version?.publicationStatus === 'DRAFT';
    const canPublishOrExecute = assembled && item.scenario.status === 'ACTIVE';
    const validation = this.validationStep(audit, audits, assembled);
    if (canReview) validation.action = 'VALIDATION';
    const publication = this.preparationPublicationStep(item, audit, audits);
    if (canPublishOrExecute && version?.publicationStatus === 'DRAFT') publication.action = 'PUBLICATION';
    const executionStep = this.executionStep(latestExecution, item);
    if (canPublishOrExecute && version?.publicationStatus === 'PUBLISHED') executionStep.action = 'EXECUTION';
    const steps: ScenarioWorkflowStep[] = [
      step('creation', 'Création du scénario', 'COMPLETED', 'Scénario enregistré par le serveur.', item.scenario.createdAt),
      step('analysis', 'Analyse IA ou préparation déterministe', assembled ? 'COMPLETED' : 'UNKNOWN',
        assembled ? 'La provenance D6 contient une compréhension et une validation serveur.' : 'Le mode utilisateur et cette preuve ne sont pas disponibles pour cette version.', null,
        provenance?.kind === 'UNAVAILABLE' ? `${provenance.code} — ${provenance.message}` : undefined),
      step('mapping', 'Mapping des capacités et mots-clés Robot', assembled ? 'COMPLETED' : 'UNKNOWN',
        assembled ? `Assemblage attesté avec ${assembly.traces.length} trace(s).` : 'Le mapping n’est pas exposé par la provenance disponible.'),
      step('preview', 'Preview et assemblage du RobotPlan', assembled ? 'COMPLETED' : 'UNKNOWN',
        assembled ? 'Un RobotPlan assemblé est lié à la provenance persistée.' : 'Aucune preuve d’assemblage consultable.'),
      validation,
      publication,
      this.certificationStep(version, certificate, certificateMatches),
      step('admission', 'Vérification d’éligibilité D6', 'UNKNOWN', 'Aucun endpoint de pré-vérification D6 en lecture seule n’est disponible.'),
      executionStep,
      this.reportStep(latestExecution, reports, reportRead)
    ];
    const active = steps.find(value => value.state === 'BLOCKED' || value.state === 'IN_PROGRESS')
      ?? steps.find(value => value.state === 'UNKNOWN')
      ?? steps.find(value => value.state === 'NOT_STARTED');
    return {
      steps,
      creationMode: 'Mode non communiqué par le backend',
      currentStage: active ? `${active.label} · ${stateLabel(active.state)}` : 'Progression documentée',
      loaded: true
    };
  }

  private validationStep(audit: ScenarioPreparationAudits | undefined,
                        audits: ScenarioWorkflowEvidence['audits'], assembled: boolean): ScenarioWorkflowStep {
    if (audits?.kind === 'UNAVAILABLE') return step('validation', 'Validation métier', 'UNKNOWN', 'Aucun statut de validation ne peut être confirmé.', null, `${audits.code} — ${audits.message}`);
    if (!audit) return step('validation', 'Validation métier', assembled ? 'UNKNOWN' : 'NOT_APPLICABLE', 'La lecture des audits n’est pas disponible pour cette provenance.');
    const receipt = audit.businessValidations.at(-1);
    return receipt ? step('validation', 'Validation métier', 'COMPLETED', 'Reçu de validation métier persisté.', receipt.validatedAt)
      : step('validation', 'Validation métier', 'NOT_STARTED', 'Aucun reçu de validation métier enregistré.');
  }

  private preparationPublicationStep(item: ScenarioWorkflowItem, audit: ScenarioPreparationAudits | undefined,
                                     audits: ScenarioWorkflowEvidence['audits']): ScenarioWorkflowStep {
    const version = this.center.currentVersion(item);
    if (audits?.kind === 'UNAVAILABLE') return step('publication', 'Préparation et publication de la version', 'UNKNOWN', 'État de préparation indisponible.', null, `${audits.code} — ${audits.message}`);
    if (version?.publicationStatus === 'PUBLISHED') return step('publication', 'Préparation et publication de la version', 'COMPLETED', 'Version publiée selon le statut serveur.', version.publishedAt);
    if (audit?.sourcePreparation) return step('publication', 'Préparation et publication de la version', 'IN_PROGRESS', 'Source Robot préparée; la version reste DRAFT.', audit.sourcePreparation.preparedAt);
    return step('publication', 'Préparation et publication de la version', version ? 'NOT_STARTED' : 'UNKNOWN',
      version ? 'La version courante est DRAFT; aucun reçu de préparation n’est enregistré.' : 'Aucune version courante disponible.');
  }

  private certificationStep(version: PersistedRobotScenarioVersionSummary | undefined,
                            result: WorkflowRead<RobotCatalogEligibility>,
                            matches: boolean): ScenarioWorkflowStep {
    if (result.kind === 'UNAVAILABLE') return step('certification', 'Certification V4 et preuves physiques V3', 'UNKNOWN', 'L’éligibilité courante du catalogue n’a pas pu être lue.', null, `${result.code} — ${result.message}`);
    if (!version || !matches) return step('certification', 'Certification V4 et preuves physiques V3', 'UNKNOWN',
      'L’éligibilité retournée concerne une autre version de configuration du catalogue.');
    return result.value.eligible
      ? step('certification', 'Certification V4 et preuves physiques V3', 'COMPLETED',
          `Éligible lors de cette lecture (catalogue V${result.value.configurationVersion}); preuves persistées revérifiées.`, null)
      : step('certification', 'Certification V4 et preuves physiques V3', 'BLOCKED', result.value.message, null, result.value.status);
  }

  private executionStep(execution: ReturnType<ScenarioWorkflowCenterService['latestExecution']>, item: ScenarioWorkflowItem): ScenarioWorkflowStep {
    if (!execution) return item.executions === null
      ? step('execution', 'Exécution Robot sécurisée', 'UNKNOWN', 'Historique d’exécution indisponible.')
      : step('execution', 'Exécution Robot sécurisée', 'NOT_STARTED', 'Aucune exécution enregistrée.');
    const status = execution.status;
    if (status === 'STARTING' || status === 'QUEUED' || status === 'RUNNING') return step('execution', 'Exécution Robot sécurisée', 'IN_PROGRESS', `Statut serveur : ${status}.`, execution.startedAt ?? execution.queuedAt);
    if (status === 'PASSED') return step('execution', 'Exécution Robot sécurisée', 'COMPLETED', 'Exécution terminée avec le statut serveur PASSED.', execution.finishedAt);
    if (status === 'FAILED' || status === 'ERROR' || status === 'TIMED_OUT') return step('execution', 'Exécution Robot sécurisée', 'BLOCKED', `Statut serveur : ${status}.`, execution.finishedAt, execution.errorMessage ?? undefined);
    return step('execution', 'Exécution Robot sécurisée', 'UNKNOWN', 'Le démarrage ou l’état Runner reste ambigu. Aucun rejeu automatique n’est proposé.', execution.queuedAt, execution.errorMessage ?? 'UNKNOWN');
  }

  private reportStep(execution: ReturnType<ScenarioWorkflowCenterService['latestExecution']>, reports: VersionedExecutionReport[] | undefined,
                    read: ScenarioWorkflowEvidence['reports']): ScenarioWorkflowStep {
    if (!execution) return step('reports', 'Consultation des rapports', 'NOT_STARTED', 'Aucune exécution ne possède de rapports.');
    if (read?.kind === 'UNAVAILABLE') return step('reports', 'Consultation des rapports', 'UNKNOWN', 'Les métadonnées des rapports ne sont pas disponibles.', null, `${read.code} — ${read.message}`);
    if (reports?.length) return step('reports', 'Consultation des rapports', 'COMPLETED', `${reports.length} rapport(s) enregistré(s).`, reports[0].createdAt);
    if (execution.status === 'QUEUED' || execution.status === 'STARTING' || execution.status === 'RUNNING') return step('reports', 'Consultation des rapports', 'NOT_STARTED', 'Les rapports ne sont pas disponibles avant la fin de l’exécution.');
    return step('reports', 'Consultation des rapports', 'UNKNOWN', 'Aucune métadonnée de rapport n’a été retournée.');
  }

  private latestStatus(item: ScenarioWorkflowItem): string | undefined { return this.center.latestExecution(item)?.status; }
  ngOnDestroy(): void { this.loadGeneration++; this.destroy$.next(); this.destroy$.complete(); }
}

function step(id: string, label: string, state: WorkflowStepState, detail: string,
              date: string | null = null, diagnostic?: string): ScenarioWorkflowStep {
  return { id, label, state, detail, date, diagnostic };
}
function stateLabel(state: WorkflowStepState): string {
  return ({ COMPLETED: 'terminé', IN_PROGRESS: 'en cours', BLOCKED: 'bloqué', NOT_STARTED: 'non commencé',
    NOT_APPLICABLE: 'non applicable', UNKNOWN: 'inconnu' } as const)[state];
}
function without<T>(source: Set<T>, value: T): Set<T> { const result = new Set(source); result.delete(value); return result; }
