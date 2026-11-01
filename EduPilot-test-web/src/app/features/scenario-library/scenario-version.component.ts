import { FrenchDatePipe } from '../../shared/ui/french-date.pipe';
import { UiMessageComponent } from '../../shared/ui/ui-message.component';
import { StatusBadgeComponent } from '../../shared/ui/status-badge.component';
import { CommonModule } from '@angular/common';
import { Component, OnDestroy, OnInit, inject } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Subject, catchError, combineLatest, forkJoin, map, of, switchMap, takeUntil } from 'rxjs';
import { PersistedRobotScenario, PersistedRobotScenarioVersion } from '../../core/models/persisted-robot-scenario.models';
import { ScenarioVersionProvenance, persistedRobotPlan, sameRobotPlan } from '../../core/models/scenario-provenance.models';
import { ProjectContextService } from '../../core/services/project-context.service';
import { RobotScenarioWorkflowApiService } from '../../core/services/robot-scenario-workflow-api.service';
import { RobotWorkflowHttpError } from '../../core/services/robot-workflow-http';
import { PageHeaderComponent } from '../../shared/ui/page-header.component';
import { BusinessReviewComponent } from './business-review.component';
import { ScenarioPublicationComponent } from './scenario-publication.component';
import { ScenarioVersionMutationGate } from './scenario-version-mutation-gate';
import { VersionExecutionPanelComponent } from '../versioned-executions/version-execution-panel.component';

type VersionView = { kind: 'waiting' | 'loading'; message: string } | { kind: 'error'; message: string }
  | { kind: 'ready'; scenario: PersistedRobotScenario; version: PersistedRobotScenarioVersion; provenance: ScenarioVersionProvenance };

@Component({
  selector: 'app-scenario-version', standalone: true, imports: [CommonModule, FrenchDatePipe, UiMessageComponent, StatusBadgeComponent, RouterLink, PageHeaderComponent, BusinessReviewComponent, ScenarioPublicationComponent, VersionExecutionPanelComponent], providers: [ScenarioVersionMutationGate],
  template: `
    <app-page-header eyebrow="Bibliothèque" title="Version du scénario" subtitle="Consultation en lecture seule des données enregistrées côté serveur." />
    <a routerLink="/scenarios" [queryParams]="returnContext">Retour au Workflow Center</a>
    @if (view.kind === 'waiting' || view.kind === 'loading') { <p role="status">{{ view.message }}</p> }
    @if (view.kind === 'error') { <app-ui-message tone="danger">{{ view.message }}</app-ui-message> }
    @if (view.kind === 'ready') {
      <section class="glass-panel">
        <h3>{{ view.scenario.businessName }} — V{{ view.version.versionNumber }}</h3>
        <p>Scénario : {{ view.scenario.id }} · État : {{ view.scenario.status }}</p>
        <p>Version : {{ view.version.id }} · Statut : <app-status-badge [status]="view.version.publicationStatus" /></p>
        <p>Origine déclarée par le serveur : <strong>{{ view.provenance.kind === 'DETERMINISTIC' ? 'Déterministe' : 'Historique' }}</strong></p>
        <h4>Description métier</h4><p class="description">{{ view.version.businessDescription }}</p>
        <p>Catalogue enregistré : V{{ view.version.catalogConfigurationVersion }}</p>
        <p>Créée le {{ view.version.createdAt | frenchDate }}</p>
        @if (view.version.publishedAt) { <p>Publiée le {{ view.version.publishedAt | frenchDate }}</p> }
      </section>
      <section class="glass-panel">
        <h3>RobotPlan enregistré</h3>
        @if (plan; as storedPlan) {
          <p>{{ storedPlan.name }}</p><ol>@for (step of storedPlan.steps; track $index) {
            <li><code>{{ step.keyword }}</code> — {{ step.arguments.join(', ') || 'Sans argument' }}</li>
          }</ol>
          <details><summary>Consulter le plan JSON</summary><pre>{{ storedPlan | json }}</pre></details>
        } @else { <p>Le plan enregistré ne peut pas être affiché sous forme structurée.</p><pre>{{ view.version.robotPlanJson }}</pre> }
      </section>
      <section class="glass-panel">
        <h3>Traces et diagnostics persistés</h3>
        @if (view.provenance.kind === 'DETERMINISTIC') {
          <p>Registre {{ view.provenance.robotPlanAssembly.registryVersion }} · Mapping {{ view.provenance.robotPlanAssembly.mappingRulesetVersion }}</p>
          <ol class="traces">@for (trace of view.provenance.robotPlanAssembly.traces; track $index) {
            <li>Étape métier {{ trace.businessStepIndex + 1 }} → étape Robot {{ trace.robotStepIndex + 1 }} : {{ trace.keywordName }}
              · {{ trace.capabilityType }} · règle {{ trace.ruleId }}
              @for (reference of trace.assertionReferences; track $index) { <span> · Assertion {{ reference.scope }} {{ reference.index + 1 }}</span> }
            </li>
          }</ol>
          <p>Aucun diagnostic d’échec enregistré dans cet assemblage réussi.</p>
          <p>Les diagnostics de preview absents de cette preuve ne sont pas reconstruits.</p>
        } @else { <p>Aucune trace de provenance déterministe fournie pour cette version historique.</p> }
      </section>
      @if (view.version.robotSource !== null && view.version.robotSource !== undefined) {
        <section class="glass-panel"><h3>Source Robot enregistrée</h3><pre>{{ view.version.robotSource }}</pre></section>
      }
      <p>Cette lecture d’archive ne démontre ni une approbation métier, ni une certification V4 actuelle, ni une autorisation de publication ou d’exécution.</p>
      @if (view.provenance.kind === 'DETERMINISTIC' && view.version.publicationStatus === 'DRAFT' && view.scenario.status === 'ACTIVE') {
        <app-business-review [scenario]="view.scenario" [version]="view.version" />
      } @else { <p>La revue de validation métier est réservée aux versions déterministes DRAFT d’un scénario actif.</p> }
      @if (view.provenance.kind === 'DETERMINISTIC') {
        <app-scenario-publication [scenario]="view.scenario" [version]="view.version" [provenance]="view.provenance" (versionRead)="acceptVersion($event)" />
      }
      @if (view.provenance.kind === 'DETERMINISTIC' && view.version.publicationStatus === 'PUBLISHED') {
        <app-version-execution-panel [projectId]="view.scenario.projectId" [scenarioId]="view.scenario.id" [versionId]="view.version.id" />
      }
    }
  `,
  styles: [`:host{display:grid;gap:18px}section{padding:22px}h3{margin-top:0}.description{white-space:pre-wrap}pre{overflow:auto;max-height:420px;background:var(--color-bg-app);padding:14px}p,li{overflow-wrap:anywhere}li+li{margin-top:8px}.error{color:var(--color-status-danger-text)}a:focus-visible,summary:focus-visible{outline:2px solid var(--color-accent-indigo);outline-offset:3px}`]
})
export class ScenarioVersionComponent implements OnInit, OnDestroy {
  private readonly context = inject(ProjectContextService);
  private readonly route = inject(ActivatedRoute);
  private readonly api = inject(RobotScenarioWorkflowApiService);
  private readonly destroy$ = new Subject<void>();
  private requestedProjectId?: string;
  view: VersionView = { kind: 'waiting', message: 'Sélectionnez le projet dans Scénarios pour consulter cette version.' };
  get returnContext(): Record<string, string> {
    const projectId = this.view.kind === 'ready' ? this.view.scenario.projectId : this.route.snapshot?.queryParamMap?.get('projectId');
    const scenarioId = this.view.kind === 'ready' ? this.view.scenario.id : this.route.snapshot?.paramMap?.get('scenarioId');
    const versionId = this.view.kind === 'ready' ? this.view.version.id : this.route.snapshot?.paramMap?.get('versionId');
    return { ...(projectId ? { projectId } : {}), ...(scenarioId ? { scenarioId } : {}), ...(versionId ? { versionId } : {}) };
  }
  get plan() { return this.view.kind === 'ready' ? persistedRobotPlan(this.view.version.robotPlanJson) : undefined; }
  acceptVersion(version: PersistedRobotScenarioVersion): void {
    if(this.view.kind==='ready'&&version.id===this.view.version.id&&version.projectId===this.view.version.projectId&&version.scenarioId===this.view.scenario.id)
      this.view={...this.view,version};
  }
  ngOnInit(): void {
    this.route.queryParamMap.pipe(takeUntil(this.destroy$)).subscribe(query => {
      this.requestedProjectId = query.get('projectId') ?? undefined;
      this.selectLinkedProject();
    });
    this.context.projects$.pipe(takeUntil(this.destroy$)).subscribe(() => this.selectLinkedProject());
    combineLatest([this.context.project$, this.route.paramMap, this.route.queryParamMap]).pipe(switchMap(([project, params, query]) => {
      const scenarioId = params.get('scenarioId'), versionId = params.get('versionId'), linkProject = query.get('projectId');
      if (!project) return of<VersionView>({ kind: 'waiting', message: 'Sélectionnez le projet dans Scénarios pour consulter cette version.' });
      if (linkProject && linkProject !== project.id) return of<VersionView>({ kind: 'waiting', message: `Ce lien concerne le projet ${linkProject}. Sélectionnez ce projet dans Scénarios.` });
      if (!scenarioId || !versionId) return of<VersionView>({ kind: 'error', message: 'Lien de version incomplet.' });
      this.view = { kind: 'loading', message: 'Chargement de la version et de sa provenance…' };
      return forkJoin({ scenario: this.api.getScenario(project.id, scenarioId), version: this.api.getVersion(project.id, scenarioId, versionId),
        provenance: this.api.getProvenance(project.id, scenarioId, versionId) }).pipe(map(({ scenario, version, provenance }): VersionView => {
          const plan = persistedRobotPlan(version.robotPlanJson);
          if (scenario.id !== scenarioId || scenario.projectId !== project.id || version.id !== versionId || version.scenarioId !== scenarioId || version.projectId !== project.id ||
              provenance.kind === 'DETERMINISTIC' && (!plan || !sameRobotPlan(plan, provenance.robotPlanAssembly.plan) || version.catalogConfigurationVersion !== provenance.robotPlanAssembly.catalogConfigurationVersion))
            throw new RobotWorkflowHttpError(409, 'VERSION_READ_INCONSISTENT', 'Les données de version et de provenance reçues ne correspondent pas.');
          return { kind: 'ready', scenario, version, provenance };
        }), catchError((error: unknown) => of<VersionView>({ kind: 'error', message: versionReadError(error) })));
    }), takeUntil(this.destroy$)).subscribe(view => this.view = view);
  }
  private selectLinkedProject(): void {
    const projectId = this.requestedProjectId;
    if (!projectId || this.context.project$.value?.id === projectId) return;
    const requested = this.context.projects$.value.find(item => item.id === projectId);
    if (requested) this.context.selectProject(requested);
  }
  ngOnDestroy(): void { this.destroy$.next(); this.destroy$.complete(); }
}
export function versionReadError(error: unknown): string {
  if (!(error instanceof RobotWorkflowHttpError)) return 'La version ne peut pas être chargée. Aucun résultat précédent n’est affiché.';
  const message = error.status === 404 ? 'Scénario ou version introuvable dans ce projet.' : error.status === 401 || error.status === 403 ? 'Accès refusé à ce projet ou à cette version.'
    : error.code === 'SCENARIO_PROVENANCE_INTEGRITY_INVALID' ? 'L’intégrité de la provenance est refusée par le serveur.'
    : error.code === 'PROVENANCE_CONTRACT_INVALID' || error.code === 'VERSION_READ_INCONSISTENT' ? 'Les données retournées sont incomplètes ou incohérentes.'
    : error.status === 0 ? 'Connexion impossible. Vous pouvez recharger explicitement la page.' : 'Lecture de la version ou de sa provenance indisponible.';
  return `${message} (${error.code}, HTTP ${error.status})`;
}
