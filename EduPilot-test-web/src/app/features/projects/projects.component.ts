import { SecurityActionDirective } from '../../shared/ui/security-action.directive';
import { DeletionOptions, DeletionService, projectDeletionFailure } from '../../shared/ui/deletion.service';
import { ProjectDeleteActionComponent, ProjectDeletionState } from './project-delete-action.component';
import { UiNotificationService } from '../../shared/ui/ui-notification.service';
import { StatusBadgeComponent } from '../../shared/ui/status-badge.component';
import { UiStateComponent } from '../../shared/ui/ui-state.component';
import { UiMessageComponent } from '../../shared/ui/ui-message.component';
import { CommonModule } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, OnDestroy, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Subject, takeUntil, finalize, from, mergeMap, catchError, of, map, debounceTime } from 'rxjs';

import { AvailableTestEngine, DEFAULT_TEST_ENGINE, testEngineLabel, EnvironmentPayload, ProjectPayload, TestEnvironment, TestProject } from '../../core/models/project.models';
import { ProjectContextService } from '../../core/services/project-context.service';
import { TestProjectService } from '../../core/services/test-project.service';
import { PageHeaderComponent } from '../../shared/ui/page-header.component';

@Component({
  selector: 'app-projects',
  standalone: true,
  imports: [SecurityActionDirective, ProjectDeleteActionComponent, StatusBadgeComponent, CommonModule, FormsModule, PageHeaderComponent, UiStateComponent, UiMessageComponent],
  template: `
    <app-page-header [compact]="true" eyebrow="Projets" title="Mes projets de test"
      subtitle="Gérez vos projets et leurs configurations de test." />
    <section class="project-controls" aria-label="Projet de travail et filtres">
      <section class="project-metrics" aria-label="Synthèse des projets">
        <div class="work-project-summary"><span>Projet de travail</span><strong>{{workProject?.name || 'Aucun projet sélectionné'}}</strong></div>
        <div class="project-count" *ngIf="projectsLoaded"><span>Accessibles</span><strong>{{projects.length}}</strong></div>
        <div class="project-count" *ngIf="projectsLoaded"><span>Actifs</span><strong>{{activeProjects}}</strong></div>
      </section>
      <details class="workflow-disclosure project-filters"><summary><span class="disclosure-title">Filtres avancés</span><span class="disclosure-summary">{{filterSummary}}</span></summary>
        <div class="disclosure-content ui-filters"><label class="ui-field">Recherche<input type="search" name="projectSearch" [(ngModel)]="search" placeholder="Nom ou description"></label><label class="ui-field">Statut<select name="projectStatus" [(ngModel)]="statusFilter"><option value="all">Tous les projets</option><option value="active">Actifs</option><option value="inactive">Inactifs</option></select></label>
        <button type="button" class="secondary-button" (click)="resetFilters()">Réinitialiser les filtres</button></div>
      </details>
      <div class="project-header-actions"><button type="button" class="primary-button" eduPilotAction="PROJECT_CREATE" [securityProject]="''" (click)="newProject()" [disabled]="saving">Nouveau projet</button></div>
    </section>
    <app-ui-message tone="danger" *ngIf="message">{{message}}</app-ui-message>
    <section class="project-layout" [class.has-detail]="selectedProject || showProjectForm">
      <section class="project-list" aria-label="Projets accessibles">
        <app-ui-state *ngIf="loadingProjects" kind="loading" title="Chargement des projets…" />
        <app-ui-state *ngIf="projectsLoaded && !projects.length" title="Aucun projet enregistré">Créez un projet pour configurer votre application cible.</app-ui-state>
        <app-ui-state *ngIf="projectsLoaded && projects.length && !filteredProjects.length" title="Aucun projet pour cette recherche">Adaptez le nom, la description ou l’état recherché.</app-ui-state>
        <article class="glass-panel project-card" *ngFor="let project of filteredProjects; trackBy: trackProject" [class.is-work-project]="workProject?.id === project.id" [class.is-inspected]="selectedProject?.id === project.id">
          <div class="section-heading project-card-heading"><h2>{{project.name}}</h2><div class="project-status-actions">
            <app-status-badge [status]="project.active ? 'ACTIVE' : 'INACTIVE'" />
            <app-project-delete-action [projectId]="project.id" [projectName]="project.name" [state]="deletionStates[project.id] || checkingDeletion"
              (deleted)="projectDeleted(project.id)" (checked)="deletionChecked(project.id, $event)" (checkFailed)="deletionFailed(project.id, $any($event))" />
          </div></div>
          <span class="work-project-badge ui-badge" data-tone="info" *ngIf="workProject?.id === project.id">Projet de travail</span>
          <p class="project-description">{{project.description || 'Description non renseignée.'}}</p>
          <small>{{project.robotConfigured ? 'Configuration Robot présente' : 'Configuration Robot à définir'}}</small>
          <div class="ui-toolbar"><button type="button" class="ghost-button" (click)="editProject(project)" [attr.aria-label]="'Consulter le projet '+project.name" [attr.aria-controls]="selectedProject?.id === project.id ? 'project-details' : null">Consulter</button>
            <button type="button" class="secondary-button" (click)="setWorkProject(project)" [disabled]="!project.active || workProject?.id === project.id">Définir comme projet de travail</button></div>
        </article>
      </section>

      <div class="configuration-column" *ngIf="selectedProject || showProjectForm">
        <form class="glass-panel form-panel project-editor" *ngIf="showProjectForm" (ngSubmit)="saveProject()">
          <h3>{{ selectedProject ? 'Modifier le projet' : 'Créer un projet' }}</h3>
          <div class="form-grid">
            <label>Nom<input name="name" [ngModel]="projectDraft.name" (ngModelChange)="onProjectNameChange($event)" maxlength="120" required></label>
            <label>Type d’application<input name="applicationType" [(ngModel)]="projectDraft.applicationType"
              pattern="[A-Z][A-Z0-9_]{1,39}" required></label>
            <label *ngIf="!selectedProject">Moteur de tests
              <select name="testEngine" [(ngModel)]="projectDraft.testEngine" required [disabled]="loadingTestEngines || !!testEnginesError || !testEngines.length" aria-describedby="test-engine-help test-engine-status">
                <option *ngFor="let engine of testEngines" [value]="engine.code">{{engine.label}}</option>
              </select>
              <small id="test-engine-status" role="status">{{loadingTestEngines ? 'Chargement des moteurs…' : testEnginesError}}</small>
              <button *ngIf="testEnginesError" type="button" class="ghost-button" (click)="loadTestEngines()">Réessayer</button>
            </label>
            <label *ngIf="selectedProject">Moteur de tests
              <input name="testEngineReadOnly" [value]="engineLabel(selectedProject.testEngine)" readonly aria-describedby="test-engine-help">
            </label>
            <p id="test-engine-help" class="wide">Le moteur de tests est défini à la création et ne peut plus être modifié.</p>
            <label class="checkbox"><input type="checkbox" name="active" [(ngModel)]="projectDraft.active"> Actif</label>
            <label class="wide">Description<textarea name="description" [(ngModel)]="projectDraft.description"
              maxlength="1000" rows="3"></textarea></label>
          </div>
          <details class="workflow-disclosure project-options" [open]="advancedOptionsOpen" (toggle)="advancedOptionsOpen = $any($event.target).open">
            <summary>Options avancées</summary>
            <div class="disclosure-content">
              <label>Identifiant technique<input name="technicalKey" [ngModel]="projectDraft.technicalKey" (ngModelChange)="onTechnicalKeyChange($event)"
                pattern="[a-z][a-z0-9-]{1,49}" maxlength="50" required [disabled]="!!selectedProject"
                [attr.aria-invalid]="technicalKeyError ? 'true' : null" [attr.aria-describedby]="technicalKeyError ? 'technical-key-help technical-key-error' : 'technical-key-help'"></label>
              <p id="technical-key-help">{{selectedProject ? 'Cet identifiant ne peut pas être modifié après la création.' : 'Généré depuis le nom : 2 à 50 caractères, commençant par une lettre minuscule, puis lettres minuscules, chiffres ou tirets.'}}</p>
              <button type="button" class="ghost-button" *ngIf="!selectedProject" (click)="regenerateTechnicalKey()">Régénérer à partir du nom</button>
            </div>
          </details>
          <app-ui-message id="technical-key-error" tone="danger" *ngIf="technicalKeyError">{{technicalKeyError}}</app-ui-message>
          <p class="warning" *ngIf="selectedProject && !selectedProject.robotConfigured">
            Ce projet n’est pas encore configuré pour Robot Framework. La génération et l’exécution restent désactivées.
          </p>
          <div class="ui-toolbar"><button [eduPilotAction]="selectedProject ? 'PROJECT_MANAGE' : 'PROJECT_CREATE'" [securityProject]="selectedProject?.id || ''" class="primary-button" [disabled]="saving || (!selectedProject && !creationEngineAvailable)">Enregistrer le projet</button><button type="button" class="secondary-button" [disabled]="saving" (click)="showProjectForm = false">Annuler</button></div>
        </form>

        <section id="project-details" class="glass-panel form-panel project-details" *ngIf="selectedProject as project" aria-labelledby="project-details-title">
          <div class="section-heading"><h2 id="project-details-title">{{project.name}}</h2><button type="button" class="ghost-button" (click)="closeDetails()">Fermer les détails</button></div>
          <h3>Informations générales</h3><p>{{project.description || 'Description non renseignée.'}}</p>
          <p>Type d’application : {{project.applicationType}} · {{project.active ? 'Projet actif' : 'Projet inactif'}}</p>
          <div class="ui-toolbar"><button type="button" class="secondary-button" [disabled]="saving" eduPilotAction="PROJECT_MANAGE" [securityProject]="selectedProject?.id" (click)="startEditing()">Modifier le projet</button><button type="button" class="secondary-button" (click)="setWorkProject(project)" [disabled]="!project.active || workProject?.id === project.id">Définir comme projet de travail</button></div>
          <p>Moteur de tests : {{engineLabel(project.testEngine)}}</p>
          <h3>Configuration</h3><p>{{project.robotConfigured ? 'Configuration Robot présente.' : 'Configuration Robot à définir.'}} Ce renseignement ne constitue pas une certification V4.</p>
          <details class="workflow-disclosure project-technical"><summary>Informations techniques du projet</summary><div class="disclosure-content"><p>Identifiant : {{project.id}}</p><p>Référence technique : {{project.technicalKey}}</p><p>Révision administrative : {{project.projectRevision}} · Version de configuration Robot : {{project.configurationVersion}}</p></div></details>
          <div class="section-heading"><h3>Environnements</h3><button class="secondary-button" eduPilotAction="PROJECT_MANAGE" [securityProject]="selectedProject?.id" (click)="newEnvironment()">Nouveau</button></div>
          <article class="environment-item" *ngFor="let environment of environments">
            <div class="section-heading"><strong>{{environment.name}}</strong><app-status-badge [status]="environment.active ? 'ACTIVE' : 'INACTIVE'" /></div>
            <button type="button" class="ghost-button" eduPilotAction="PROJECT_MANAGE" [securityProject]="selectedProject?.id" (click)="editEnvironment(environment)" [attr.aria-label]="'Modifier l’environnement '+environment.name">Modifier</button>
            <details class="workflow-disclosure"><summary>Informations techniques de l’environnement</summary><div class="disclosure-content"><p>Code : {{environment.code}} · Identifiant : {{environment.id}}</p><p>Projet : {{environment.projectId}}</p><p>Navigateur : {{environment.browserBaseUrl}}</p><p>Runner : {{environment.runnerBaseUrl}}</p></div></details>
          </article>
          <app-ui-state *ngIf="loadingEnvironments" kind="loading" title="Chargement des environnements…" />
          <app-ui-state *ngIf="!loadingEnvironments && !environments.length && !message" title="Aucun environnement enregistré" />
          <form class="environment-form" *ngIf="showEnvironmentForm" (ngSubmit)="saveEnvironment()">
            <div class="form-grid">
              <label>Code<input name="code" [(ngModel)]="environmentDraft.code" required
                pattern="[A-Z][A-Z0-9_]{1,19}" [disabled]="!!selectedEnvironment"></label>
              <label>Nom<input name="environmentName" [(ngModel)]="environmentDraft.name" required></label>
              <label class="wide">URL navigateur<input name="browserBaseUrl" type="url"
                [(ngModel)]="environmentDraft.browserBaseUrl" required maxlength="500" placeholder="Adresse de l’application depuis votre navigateur"></label>
              <label class="wide">URL du service d'exécution Robot<input name="runnerBaseUrl" type="url"
                [(ngModel)]="environmentDraft.runnerBaseUrl" (ngModelChange)="clearEnvironmentError('runnerBaseUrl')" required maxlength="500"
                placeholder="Adresse de l’application vue depuis Robot Runner"
                [attr.aria-invalid]="environmentErrors.runnerBaseUrl ? 'true' : null"
                [attr.aria-describedby]="environmentErrors.runnerBaseUrl ? 'runner-url-help runner-url-error' : 'runner-url-help'">
                <small id="runner-url-help">URL de la cible testée, accessible depuis Robot Runner. Ce champ ne désigne pas l’API du Runner, configurée séparément.</small>
                <span id="runner-url-error" class="field-error" role="alert" *ngIf="environmentErrors.runnerBaseUrl">{{environmentErrors.runnerBaseUrl}}</span>
              </label>
              <label class="checkbox"><input type="checkbox" name="environmentActive"
                [(ngModel)]="environmentDraft.active"> Actif</label>
            </div>
            <div class="ui-toolbar"><button eduPilotAction="PROJECT_MANAGE" [securityProject]="selectedProject?.id" class="primary-button" [disabled]="saving">Enregistrer l’environnement</button><button type="button" class="secondary-button" [disabled]="saving" (click)="showEnvironmentForm = false">Annuler</button></div>
          </form>
        </section>
      </div>
    </section>
  `,
  styles: [`
    .project-card-heading{flex-wrap:nowrap;align-items:flex-start}.project-card-heading h2{min-width:0;flex:1;align-self:center}
    .project-status-actions{display:flex;align-items:center;gap:8px;flex:none}
    .field-error { color: var(--color-status-danger-text); font-size: 13px; }
    .environment-form small { color: var(--color-text-secondary); font-weight: 400; }
    .project-options { margin-bottom: 16px; }.project-options p { font-size: 13px; color: var(--color-text-secondary); }
    .project-controls { display: flex; flex-wrap: wrap; align-items: start; gap: 10px 14px; min-width: 0; }
    .project-metrics { display: grid; grid-template-columns: minmax(0, 1fr) auto auto; flex: 3 1 260px; min-width: 0; padding: 10px 0; border: 1px solid var(--color-border-separator); border-radius: 12px; background: var(--color-surface); }
    .project-metrics > div { display: grid; align-content: center; gap: 4px; min-width: 0; padding: 0 12px; }
    .project-metrics .project-count { text-align: center; border-left: 1px solid var(--color-border-separator); }
    .project-metrics strong { font-size: 16px; overflow-wrap: anywhere; }
    .project-filters { flex: 5 1 400px; min-width: 0; }
    .project-filters > summary { padding: 10px 12px; flex-wrap: wrap; gap: 4px 10px; }
    .project-filters .disclosure-summary { flex-basis: 100%; order: 3; }
    .project-filters .disclosure-content { padding: 12px; }
    .project-filters .ui-filters { grid-template-columns: repeat(auto-fit, minmax(min(100%, 150px), 1fr)); gap: 10px; }
    .project-filters input, .project-filters select { min-width: 0; box-sizing: border-box; }
    .project-filters button { min-width: 0; white-space: normal; }
    .project-header-actions { flex: none; align-self: start; padding-top: 12px; max-width: 100%; }
    @media (max-width: 600px) {
      .project-controls { flex-direction: column; align-items: stretch; gap: 8px; }
      .project-controls .project-metrics, .project-filters { flex: none; }
      .project-filters .ui-filters { grid-template-columns: minmax(0, 1fr); }
      .project-header-actions { padding-top: 0; }
      .project-header-actions button { max-width: 100%; white-space: normal; }
    }
    :host{display:grid;gap:12px;min-width:0}.project-metrics span,.project-card small{font-size:13px;color:var(--color-text-secondary)}.project-list{display:grid;gap:12px;align-content:start}.project-card{display:grid;gap:12px;padding:16px;min-width:0;overflow-wrap:anywhere}.project-card h2,.project-details h2{font-size:18px;margin:0}.project-card p{margin:0}.project-description{color:var(--color-text-secondary);display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden}.project-card.is-work-project{border-color:var(--color-accent-indigo)}.project-card.is-inspected{box-shadow:inset 3px 0 var(--color-accent-indigo)}.work-project-badge{justify-self:start}.project-details p,.project-details strong{overflow-wrap:anywhere;min-width:0}.project-details h3{font-size:16px;margin-top:20px}.project-technical{margin:16px 0}
    .admin-panel, .form-panel { padding: 20px; }
    .admin-panel { display: flex; align-items: end; gap: 16px; flex-wrap: wrap; }
    .admin-panel label { flex: 1; min-width: min(280px, 100%); }
    .admin-panel small { color: var(--color-text-secondary); }
    .project-layout { display: grid; gap: 18px; }
    .project-layout.has-detail { grid-template-columns: minmax(260px,1fr) minmax(0,1fr); }
    .project-layout:not(.has-detail) .project-list { grid-template-columns: repeat(auto-fit,minmax(min(100%,320px),1fr)); }
    .configuration-column { min-width:0; display: grid; gap: 18px; align-content: start; }
    .section-heading { display: flex; flex-wrap:wrap; justify-content: space-between; align-items: center; gap: 12px; }
    .environment-item { display: grid; width: 100%; gap: 8px; margin-top: 10px; padding: 12px;
      border: 1px solid var(--color-border-separator); border-radius: 10px; text-align: left; background: var(--color-surface); }
    .form-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 14px; margin-bottom: 16px; }
    label { display: grid; gap: 6px; font-weight: 600; }
    input, textarea, select { width: 100%; padding: 10px; border: 1px solid var(--color-border-separator); border-radius: 8px; }
    select[name=testEngine] { appearance: auto; cursor: pointer; min-height: 42px; padding-right: 28px; }
    .wide { grid-column: 1 / -1; }.checkbox { display: flex; align-items: center; }.checkbox input { width: auto; }
    .warning { padding: 12px; color: var(--color-status-warning-text); background: var(--color-status-warning-bg); border-radius: 8px; }
    .environment-form { margin-top: 18px; padding-top: 18px; border-top: 1px solid var(--color-border-separator); }
    @media (max-width: 850px) { .project-layout.has-detail, .form-grid { grid-template-columns: 1fr; }.wide { grid-column: auto; } }
  `]
})
export class ProjectsComponent implements OnInit, OnDestroy {
  testEngines: AvailableTestEngine[] = [];
  loadingTestEngines = false;
  testEnginesError = '';
  get creationEngineAvailable(): boolean {
    return !this.loadingTestEngines && !this.testEnginesError && this.testEngines.some(engine => engine.code === this.projectDraft.testEngine);
  }
  loadTestEngines(): void {
    if (this.loadingTestEngines) return;
    this.loadingTestEngines = true;
    this.testEnginesError = '';
    this.testEngines = [];
    this.api.listTestEngines().pipe(takeUntil(this.destroy$), finalize(() => this.loadingTestEngines = false)).subscribe({
      next: engines => {
        this.testEngines = engines;
        if (!engines.length) this.testEnginesError = 'Aucun moteur de tests disponible. Réessayez ultérieurement.';
      },
      error: () => this.testEnginesError = 'Impossible de charger les moteurs de tests. Réessayez.'
    });
  }
  readonly engineLabel = testEngineLabel;
  private readonly destroy$ = new Subject<void>();
  private environmentGeneration = 0;
  private projectListGeneration = 0;
  private readonly deletionCancel$ = new Subject<void>();
  private readonly deletionReload$ = new Subject<void>();
  private readonly deletionApi = inject(DeletionService);
  readonly checkingDeletion: ProjectDeletionState = { status: 'checking' };
  deletionStates: Record<string, ProjectDeletionState> = {};
  trackProject(_index: number, project: TestProject): string { return project.id; }
  private markDeletionChecking(): void {
    this.deletionCancel$.next();
    this.deletionStates = Object.fromEntries(this.projects.map(p => [p.id, this.checkingDeletion]));
  }
  refreshDeletionStates(): void {
    this.markDeletionChecking();
    from(this.projects).pipe(mergeMap(project => this.deletionApi.projectOptions(project.id).pipe(
      map(options => ({ id: project.id, state: { status: 'ready', options } as ProjectDeletionState })),
      catchError(error => of({ id: project.id, state: this.deletionFailureState(error) }))
    ), 4), takeUntil(this.deletionCancel$), takeUntil(this.destroy$)).subscribe(result => {
      this.deletionStates = { ...this.deletionStates, [result.id]: result.state };
    });
  }
  deletionChecked(id: string, options: DeletionOptions): void {
    this.deletionStates = { ...this.deletionStates, [id]: { status: 'ready', options } };
  }
  deletionFailed(id: string, error: { status?: number; error?: { code?: string } }): void {
    this.deletionStates = { ...this.deletionStates, [id]: this.deletionFailureState(error) };
  }
  private deletionFailureState(error: { status?: number; error?: { code?: string } }): ProjectDeletionState {
    return { status: error.status === 401 || error.status === 403 || error.error?.code === 'ADMIN_API_DISABLED' ? 'forbidden' : 'unavailable', reason: projectDeletionFailure(error) };
  }
  search = '';
  statusFilter: 'all' | 'active' | 'inactive' = 'all';
  projectsLoaded = false;
  workProject?: TestProject;
  showProjectForm = false;
  advancedOptionsOpen = false;
  technicalKeyError = '';
  private technicalKeyCustomized = false;
  loadingProjects = false;
  loadingEnvironments = false;
  private readonly notifications = inject(UiNotificationService);
  private readonly api = inject(TestProjectService);
  private readonly context = inject(ProjectContextService);
  projects: TestProject[] = [];
  environments: TestEnvironment[] = [];
  selectedProject?: TestProject;
  selectedEnvironment?: TestEnvironment;
  saving = false;
  message = '';
  showEnvironmentForm = false;
  projectDraft: ProjectPayload = this.emptyProject();
  environmentErrors: Partial<Record<keyof EnvironmentPayload, string>> = {};
  environmentDraft: EnvironmentPayload = this.emptyEnvironment();

  ngOnInit(): void {
    this.context.project$.pipe(takeUntil(this.destroy$)).subscribe(project => this.workProject = project);
    this.deletionReload$.pipe(debounceTime(250), takeUntil(this.destroy$)).subscribe(() => this.refreshDeletionStates());
    this.loadProjects();
    this.loadTestEngines();
  }
  get activeProjects(): number { return this.projects.filter(project => project.active).length; }
  get filteredProjects(): TestProject[] {
    const query = this.normalize(this.search.trim());
    return this.projects.filter(project => (!query || this.normalize(project.name + ' ' + (project.description ?? '')).includes(query))
      && (this.statusFilter === 'all' || project.active === (this.statusFilter === 'active')));
  }
  get filterSummary(): string { return [this.search.trim() ? `Recherche : ${this.search.trim()}` : '', this.statusFilter === 'all' ? '' : this.statusFilter === 'active' ? 'Statut : Actif' : 'Statut : Inactif'].filter(Boolean).join(' · ') || 'Aucun filtre supplémentaire'; }
  resetFilters(): void { this.search = ''; this.statusFilter = 'all'; }
  private normalize(value: string): string { return value.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLocaleLowerCase('fr-FR'); }
  setWorkProject(project: TestProject): void { if (project.active && this.workProject?.id !== project.id) this.context.selectProject(project); }
  startEditing(): void { if (this.selectedProject) { this.projectDraft = { ...this.selectedProject }; this.resetTechnicalKeyState(); this.showProjectForm = true; } }
  closeDetails(): void { ++this.environmentGeneration; this.selectedProject = undefined; this.selectedEnvironment = undefined; this.environments = []; this.loadingEnvironments = false; this.showProjectForm = false; this.showEnvironmentForm = false; }

  projectDeleted(id: string): void {
    if (this.selectedProject?.id === id) this.closeDetails();
    if (this.workProject?.id === id) this.context.selectProject(undefined);
    this.loadProjects();
    this.context.refresh();
  }
  refreshAuthorization(): void {
    this.markDeletionChecking();
    this.deletionReload$.next();
  }
  newProject(): void { this.showProjectForm = true; this.message = ''; ++this.environmentGeneration; this.loadingEnvironments = false; this.showEnvironmentForm = false; this.selectedEnvironment = undefined; this.selectedProject = undefined; this.environments = []; this.projectDraft = this.emptyProject(); this.resetTechnicalKeyState(); }
  editProject(project: TestProject, preserveFeedback = false): void {
    this.showProjectForm = false; this.selectedEnvironment = undefined;
    if (!preserveFeedback) { this.message = ''; }
    this.environmentErrors = {};
    this.selectedProject = project; this.projectDraft = { ...project, testEngine: project.testEngine ?? DEFAULT_TEST_ENGINE }; this.resetTechnicalKeyState(); this.showEnvironmentForm = false;
    const generation = ++this.environmentGeneration;
    this.environments = []; this.loadingEnvironments = true;
    this.api.listEnvironments(project.id).pipe(takeUntil(this.destroy$), finalize(() => {
      if (generation === this.environmentGeneration) this.loadingEnvironments = false;
    })).subscribe({
      next: items => { if (generation === this.environmentGeneration && this.selectedProject?.id === project.id)
        this.environments = items.filter(item => item.projectId === project.id); },
      error: () => { if (generation === this.environmentGeneration) this.message = 'Les environnements de ce projet sont indisponibles.'; }
    });
  }
  private resetTechnicalKeyState(): void {
    this.technicalKeyCustomized = false;
    this.technicalKeyError = '';
    this.advancedOptionsOpen = false;
  }
  onProjectNameChange(name: string): void {
    this.projectDraft.name = name;
    if (!this.selectedProject && !this.technicalKeyCustomized) this.regenerateTechnicalKey();
  }
  onTechnicalKeyChange(value: string): void {
    if (this.selectedProject) return;
    this.technicalKeyCustomized = true;
    this.projectDraft.technicalKey = value;
    this.technicalKeyError = this.validTechnicalKey(value) ? '' : this.invalidTechnicalKeyMessage();
  }
  regenerateTechnicalKey(): void {
    if (this.selectedProject) return;
    this.technicalKeyCustomized = false;
    const candidate = this.projectDraft.name.normalize('NFKD').replace(/\p{M}/gu, '').toLowerCase()
      .replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 50).replace(/-+$/g, '');
    this.projectDraft.technicalKey = this.validTechnicalKey(candidate) ? candidate : '';
    this.technicalKeyError = this.projectDraft.name.trim() && !this.projectDraft.technicalKey
      ? 'Le nom ne permet pas de générer un identifiant valide. Personnalisez-le dans les options avancées : 2 à 50 caractères, en commençant par une lettre minuscule.'
      : '';
  }
  private validTechnicalKey(value: string): boolean { return /^[a-z][a-z0-9-]{1,49}$/.test(value.trim()); }
  private invalidTechnicalKeyMessage(): string {
    return 'L’identifiant technique doit contenir 2 à 50 caractères : une lettre minuscule initiale, puis des lettres minuscules, chiffres ou tirets. Vérifiez les options avancées.';
  }
  saveProject(): void {
    if (!this.selectedProject && !this.creationEngineAvailable) return;
    if (!this.validTechnicalKey(this.projectDraft.technicalKey)) {
      this.technicalKeyError = this.invalidTechnicalKeyMessage();
      this.advancedOptionsOpen = true;

      return;
    }
    this.technicalKeyError = '';
    this.saving = true; this.message = '';
    const generation = this.environmentGeneration;
    const creating = !this.selectedProject;
    const operation = this.selectedProject
      ? this.api.updateProject(this.selectedProject.id, this.projectDraft)
      : this.api.createProject(this.projectDraft);
    operation.pipe(takeUntil(this.destroy$), finalize(() => this.saving = false)).subscribe({
      next: (project) => {
        if (creating && generation === this.environmentGeneration) this.context.selectProject(project);
        this.loadProjects(project.id, generation); this.context.refresh(); this.notifications.show('success', 'Projet enregistré.');
      },
      error: (error: HttpErrorResponse) => {
        this.message = this.projectErrorMessage(error);
        if (error.error?.code === 'PROJECT_TECHNICAL_KEY_CONFLICT' && generation === this.environmentGeneration && !this.selectedProject) {
          this.advancedOptionsOpen = true;
          this.technicalKeyCustomized = true;
        }
      }
    });
  }
  newEnvironment(): void { this.environmentErrors = {}; this.message = ''; this.selectedEnvironment = undefined; this.environmentDraft = this.emptyEnvironment(); this.showEnvironmentForm = true; }
  editEnvironment(environment: TestEnvironment): void {
    this.environmentErrors = {}; this.message = '';
    this.selectedEnvironment = environment; this.environmentDraft = { ...environment }; this.showEnvironmentForm = true;
  }
  saveEnvironment(): void {
    if (!this.selectedProject || this.saving) return;
    this.environmentErrors = {};
    this.message = '';
    if (!this.environmentDraft.runnerBaseUrl.trim()) {
      this.environmentErrors.runnerBaseUrl = "L'URL du service d'exécution Robot est obligatoire.";
      return;
    }
    this.saving = true; this.message = '';
    const project = this.selectedProject;
    const generation = this.environmentGeneration;
    const operation = this.selectedEnvironment
      ? this.api.updateEnvironment(project.id, this.selectedEnvironment.id, this.environmentDraft)
      : this.api.createEnvironment(project.id, this.environmentDraft);
    operation.pipe(takeUntil(this.destroy$), finalize(() => this.saving = false)).subscribe({
      next: () => {
        if (generation === this.environmentGeneration) {
          this.editProject(project, true); this.notifications.show('success', 'Environnement enregistré.');
        }
        this.context.refresh();
        this.refreshDeletionStates();
      },
      error: (error: HttpErrorResponse) => {
        if (generation !== this.environmentGeneration) return;
        this.handleEnvironmentError(error);
      }
    });
  }
  clearEnvironmentError(field: keyof EnvironmentPayload): void { delete this.environmentErrors[field]; }

  private handleEnvironmentError(error: HttpErrorResponse): void {
    const { code, field, message } = error.error ?? {};
    const labels: Record<string, string> = {
      code: 'Code', name: 'Nom', browserBaseUrl: 'URL navigateur',
      runnerBaseUrl: "URL du service d'exécution Robot"
    };
    if (error.status === 400 && code === 'PROJECT_DATA_INVALID' && typeof field === 'string' && Object.prototype.hasOwnProperty.call(labels, field)) {
      const required = field === 'runnerBaseUrl' && (!this.environmentDraft.runnerBaseUrl.trim()
        || /ne doit pas être vide|must not be blank|obligatoire/i.test(String(message)));
      const detail = required ? "L'URL du service d'exécution Robot est obligatoire."
        : `${labels[field]} : ${typeof message === 'string' ? message : 'valeur invalide.'}`;
      if (field === 'runnerBaseUrl') this.environmentErrors.runnerBaseUrl = detail;
      else this.message = detail;
      return;
    }
    if (error.status === 401) this.message = 'Accès refusé par le serveur. Vérifiez les autorisations de cet environnement.';
    else if (error.status === 403) this.message = 'Le serveur refuse l’enregistrement de cet environnement : accès ou permission insuffisante.';
    else if (error.status === 404 || code === 'PROJECT_CONTEXT_NOT_FOUND') this.message = 'Projet ou environnement introuvable dans ce contexte.';
    else if (error.status === 503 && code === 'ADMIN_API_DISABLED') this.message = 'L’administration est désactivée par le serveur.';
    else if (typeof message === 'string' && message.trim()) this.message = `${message}${typeof code === 'string' ? ' (' + code + ')' : ''}`;
    else this.message = `L’environnement n’a pas pu être enregistré${error.status ? ' (HTTP ' + error.status + ')' : ' : connexion au serveur indisponible'}.`;
  }
  private loadProjects(selectId?: string, generation = this.environmentGeneration): void {
    this.loadingProjects = true;
    const listGeneration = ++this.projectListGeneration;
    this.markDeletionChecking();
    this.api.listProjects().pipe(takeUntil(this.destroy$), finalize(() => {
      if (listGeneration === this.projectListGeneration) this.loadingProjects = false;
    })).subscribe({ next: (projects) => {
      if (listGeneration !== this.projectListGeneration) return;
      this.projectsLoaded = true; this.projects = projects; this.refreshDeletionStates();
      const selected = projects.find((item) => item.id === selectId);
      if (selected && generation === this.environmentGeneration) this.editProject(selected, true);
    }, error: () => {
      if (listGeneration !== this.projectListGeneration) return;
      this.projectsLoaded = false;
      this.deletionStates = Object.fromEntries(this.projects.map(p => [p.id, this.deletionFailureState({})]));
      this.message = 'La liste des projets est indisponible. Réessayez après vérification de la connexion.';
    } });
  }
  ngOnDestroy(): void { ++this.environmentGeneration; this.destroy$.next(); this.destroy$.complete(); this.deletionCancel$.complete(); this.deletionReload$.complete(); }
  private emptyProject(): ProjectPayload {
    return { technicalKey: '', name: '', description: '', applicationType: 'WEB', testEngine: DEFAULT_TEST_ENGINE, active: true, projectRevision: 1 };
  }
  private emptyEnvironment(): EnvironmentPayload {
    return { code: 'LOCAL', name: 'Local', browserBaseUrl: '', runnerBaseUrl: '', active: true };
  }

  private projectErrorMessage(error: HttpErrorResponse): string {
    if (error.error?.code === 'PROJECT_TECHNICAL_KEY_CONFLICT') {
      return 'Cet identifiant technique est déjà utilisé. Personnalisez-le dans les options avancées, puis réessayez.';
    }
    if (error.status === 401) return 'Accès refusé par le serveur. Vérifiez les autorisations de cet environnement.';
    if (error.status === 503) return 'Administration indisponible : vérifiez le diagnostic de sécurité du serveur.';
    if (error.error?.message) {
      const field = error.error.field ? ` (${error.error.field})` : '';
      return `${error.error.message}${field}`;
    }
    return 'Enregistrement refusé. Vérifiez le projet et réessayez.';
  }
}
