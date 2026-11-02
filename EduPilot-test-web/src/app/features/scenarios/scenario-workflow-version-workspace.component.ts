import { StructuredVersionEditorComponent } from './structured-version-editor.component';
import { DraftFromPreviewReceipt } from '../../core/models/robot-scenario-workflow.models';
import { FrenchDatePipe } from '../../shared/ui/french-date.pipe';
import { CommonModule } from '@angular/common';
import { Component, ElementRef, EventEmitter, Input, OnChanges, OnDestroy, Output, SimpleChanges, inject } from '@angular/core';
import { Observable, Subject, catchError, forkJoin, map, of, switchMap, takeUntil } from 'rxjs';
import { PersistedRobotScenario, PersistedRobotScenarioVersion } from '../../core/models/persisted-robot-scenario.models';
import { PublicationOperation, ScenarioPreparationAudits } from '../../core/models/robot-scenario-workflow.models';
import { ScenarioVersionProvenance, isScenarioVersionProvenance, persistedRobotPlan, sameRobotPlan } from '../../core/models/scenario-provenance.models';
import { RobotScenarioWorkflowApiService } from '../../core/services/robot-scenario-workflow-api.service';
import { RobotWorkflowHttpError } from '../../core/services/robot-workflow-http';
import { BusinessReviewComponent } from '../scenario-library/business-review.component';
import { ScenarioPublicationComponent } from '../scenario-library/scenario-publication.component';
import { ScenarioVersionMutationGate } from '../scenario-library/scenario-version-mutation-gate';
import { ScenarioPublicationSession } from '../scenario-library/scenario-publication.state';
import { VersionExecutionPanelComponent } from '../versioned-executions/version-execution-panel.component';
import { LifecycleStepId, VersionLifecycleComponent } from './version-lifecycle.component';
import { isPreparationAudits, isPublicationOperation } from '../scenario-library/scenario-publication.contract';
import { ScenarioWorkflowAction } from './scenario-workflow-center.models';

type OptionalEvidence<T> = { kind: 'AVAILABLE'; value: T } | { kind: 'NOT_FOUND' } | { kind: 'UNAVAILABLE'; message: string } | { kind: 'NOT_APPLICABLE' };
type VersionWorkspaceView = { kind: 'loading' } | { kind: 'error'; message: string } | {
  kind: 'ready'; scenario: PersistedRobotScenario; version: PersistedRobotScenarioVersion; provenance: ScenarioVersionProvenance;
  historicalAudits: OptionalEvidence<ScenarioPreparationAudits>; historicalOperation: OptionalEvidence<PublicationOperation>;
};

@Component({
  selector: 'app-scenario-workflow-version-workspace', standalone: true,
  imports: [StructuredVersionEditorComponent, CommonModule, FrenchDatePipe, BusinessReviewComponent, ScenarioPublicationComponent, VersionExecutionPanelComponent, VersionLifecycleComponent],
  providers: [ScenarioVersionMutationGate],
  template: `
    <section class="version-workspace" aria-label="Workflow de la version">
      <p *ngIf="view.kind === 'ready'" class="workspace-context">{{ view.scenario.businessName }} · {{ view.version.id }} · {{ view.version.publicationStatus }}</p>

      <p *ngIf="view.kind === 'loading'" role="status">Lecture de la version et de sa provenance…</p>
      <p *ngIf="view.kind === 'error'" role="alert" class="error">{{ view.message }}</p>

      <ng-container *ngIf="view.kind === 'ready'">
        <app-structured-version-editor *ngIf="view.scenario.status === 'ACTIVE'"
          [projectId]="projectId" [scenarioId]="scenarioId" [versionId]="versionId" [status]="view.version.publicationStatus"
          [provenanceKind]="view.provenance.kind"
          [autoOpen]="activeAction === 'EDIT'" (versionCreated)="versionCreated.emit($event)" (saved)="reloadAfterEdit()" />
        <app-version-lifecycle [version]="view.version" [provenance]="view.provenance"
          [audits]="lifecycleAudits" [operation]="lifecycleOperation" [loading]="lifecycleLoading" [error]="lifecycleError"
          (sectionRequested)="navigateToStep($event)" (refreshRequested)="refreshLifecycle()" />
        <section class="workspace-section" data-section="metadata" [id]="'version-section-' + versionId + '-metadata'">
          <button type="button" class="section-toggle" [attr.aria-expanded]="sectionOpen.metadata" (click)="toggleSection('metadata')"><span>{{ sectionOpen.metadata ? '⌄' : '›' }}</span><strong>1. Métadonnées et provenance</strong><span class="section-status">{{ view.version.publicationStatus }}</span></button>
          <div class="section-content" [hidden]="!sectionOpen.metadata">
            <h4 data-lifecycle-target="design" tabindex="-1">Métadonnées et provenance persistées</h4>
            <dl class="metadata">
              <div><dt>Identifiant de version</dt><dd>{{ view.version.id }}</dd></div><div><dt>État du scénario</dt><dd>{{ view.scenario.status }}</dd></div>
              <div><dt>Créée</dt><dd>{{ view.version.createdAt | frenchDate }}</dd></div><div><dt>Publication</dt><dd>{{ view.version.publishedAt ? (view.version.publishedAt | frenchDate) : 'Non publiée' }}</dd></div>
              <div><dt>Suite Robot publiée</dt><dd>{{ view.version.publishedSuiteReference || 'Aucune' }}</dd></div><div><dt>SHA-256 source</dt><dd>{{ view.version.robotSourceSha256 || 'Indisponible' }}</dd></div>
              <div><dt>Provenance serveur</dt><dd>{{ view.provenance.generationMode === 'HUMAN_STRUCTURED' ? 'Association humaine V4, compilation déterministe signée' : view.provenance.kind === 'DETERMINISTIC' ? 'D6 déterministe vérifiée' : 'Historique / document de travail non compilé' }}</dd></div>
              <div><dt>Catalogue</dt><dd>V{{ view.version.catalogConfigurationVersion }}</dd></div>
            </dl>
            <p>Cette lecture confirme la provenance persistée; elle ne certifie pas l’éligibilité V4 actuelle d’un catalogue.</p>
            <ng-container *ngIf="view.provenance.kind === 'DETERMINISTIC'">
              <p>Registre {{ view.provenance.robotPlanAssembly.registryVersion }} · Mapping {{ view.provenance.robotPlanAssembly.mappingRulesetVersion }}</p>
              <ol class="traces"><li *ngFor="let trace of view.provenance.robotPlanAssembly.traces">Étape métier {{ trace.businessStepIndex + 1 }} → étape Robot {{ trace.robotStepIndex + 1 }} : {{ trace.keywordName }} · {{ trace.capabilityType }} · règle {{ trace.ruleId }}</li></ol>
            </ng-container>
            <p *ngIf="view.provenance.kind === 'HISTORICAL'">Aucune provenance déterministe D6 n’est déclarée pour cette version.</p>
          </div>
        </section>

        <section class="workspace-section" data-section="robot" [id]="'version-section-' + versionId + '-robot'">
          <button type="button" class="section-toggle" [attr.aria-expanded]="sectionOpen.robot" (click)="toggleSection('robot')"><span>{{ sectionOpen.robot ? '⌄' : '›' }}</span><strong>2. RobotPlan et source Robot</strong><span class="section-status">{{ plan ? 'Disponible' : 'Partiel' }}</span></button>
          <div class="section-content" [hidden]="!sectionOpen.robot">
            <h4>Description du scénario</h4><p class="description">{{ view.version.businessDescription }}</p>
            <h4>RobotPlan enregistré</h4>
            <ng-container *ngIf="plan; else rawPlan"><p>{{ plan.name }}</p><ol><li *ngFor="let step of plan.steps"><code>{{ step.keyword }}</code> — {{ step.arguments.join(', ') || 'Sans argument' }}</li></ol><details><summary>RobotPlan JSON</summary><pre>{{ plan | json }}</pre></details></ng-container>
            <ng-template #rawPlan><p>Le plan enregistré ne peut pas être affiché sous forme structurée.</p><pre>{{ view.version.robotPlanJson }}</pre></ng-template>
            <details *ngIf="view.version.robotSource !== null && view.version.robotSource !== undefined"><summary>Consulter la source Robot enregistrée</summary><pre class="source">{{ view.version.robotSource }}</pre></details>
            <p *ngIf="view.version.robotSource === null || view.version.robotSource === undefined" class="workflow-note">Aucune source Robot consultable n’est persistée.</p>
          </div>
        </section>

        <section class="workspace-section" data-section="audits" [id]="'version-section-' + versionId + '-audits'">
          <button type="button" class="section-toggle" [attr.aria-expanded]="sectionOpen.audits" (click)="toggleSection('audits')"><span>{{ sectionOpen.audits ? '⌄' : '›' }}</span><strong>3. Audits et validation métier</strong><span class="section-status">{{ view.provenance.kind === 'DETERMINISTIC' ? 'Preuves serveur' : 'Lecture seule' }}</span></button>
          <div class="section-content" [hidden]="!sectionOpen.audits">
            <app-business-review *ngIf="visited.audits && canReview" [scenario]="view.scenario" [version]="view.version" />
            <p *ngIf="visited.audits && !canReview" class="workflow-note">La validation métier est disponible uniquement pour un DRAFT déterministe d’un scénario actif.</p>
            <app-scenario-publication *ngIf="view.provenance.kind === 'DETERMINISTIC'"
              [hidden]="!sectionOpen.audits" mode="AUDITS" [scenario]="view.scenario" [version]="view.version" [provenance]="view.provenance"
              (sessionReady)="acceptPublicationSession($event)" (versionRead)="acceptVersion($event)" />
            <ng-container *ngIf="view.provenance.kind === 'HISTORICAL'">
              <h4 data-lifecycle-target="validation" tabindex="-1">Validation métier enregistrée</h4>
              <p *ngIf="view.historicalAudits.kind === 'UNAVAILABLE'" role="status">Lecture des audits indisponible : {{ view.historicalAudits.message }}</p>
              <p *ngIf="view.historicalAudits.kind === 'NOT_FOUND'">Aucun audit de validation ou de préparation enregistré.</p>
              <ng-container *ngIf="view.historicalAudits.kind === 'AVAILABLE'">
                <article *ngFor="let receipt of view.historicalAudits.value.businessValidations" class="evidence-row"><strong>Validation {{ receipt.id }}</strong><span>{{ receipt.validatedAt | frenchDate }}</span><code>{{ receipt.contentHash }}</code></article>
                <p *ngIf="!view.historicalAudits.value.businessValidations.length">Aucun audit de validation métier enregistré.</p>
                <ng-container *ngIf="view.historicalAudits.value.sourcePreparation as preparation"><h4 data-lifecycle-target="preparation" tabindex="-1">Préparation de source</h4><dl class="metadata">
                  <div><dt>Validation liée</dt><dd>{{ preparation.validationId }}</dd></div><div><dt>SHA-256</dt><dd>{{ preparation.sourceSha256 }}</dd></div><div><dt>Taille</dt><dd>{{ preparation.sourceBytes }} octets</dd></div>
                  <div><dt>Générateur</dt><dd>{{ preparation.generatorVersion }}</dd></div><div><dt>Certification archivée</dt><dd>{{ preparation.certificationHash }}</dd></div><div><dt>Préparée</dt><dd>{{ preparation.preparedAt | frenchDate }}</dd></div>
                </dl></ng-container>
                <p data-lifecycle-target="preparation" tabindex="-1" *ngIf="!view.historicalAudits.value.sourcePreparation">Aucune préparation source enregistrée.</p>
              </ng-container>
            </ng-container>
          </div>
        </section>

        <section class="workspace-section" data-section="publication" [id]="'version-section-' + versionId + '-publication'">
          <button type="button" class="section-toggle" [attr.aria-expanded]="sectionOpen.publication" (click)="toggleSection('publication')"><span>{{ sectionOpen.publication ? '⌄' : '›' }}</span><strong>4. Publication</strong><span class="section-status">{{ view.version.publicationStatus }}</span></button>
          <div class="section-content" [hidden]="!sectionOpen.publication">
            <app-scenario-publication *ngIf="view.provenance.kind === 'DETERMINISTIC' && visited.publication && publicationSession"
              [scenario]="view.scenario" [version]="view.version" [provenance]="view.provenance" mode="PUBLICATION" [sharedSession]="publicationSession"
              (versionRead)="acceptVersion($event)" />
            <p *ngIf="view.provenance.kind === 'HISTORICAL'" class="workflow-note">Cette version historique est consultable. Aucune action de publication n’est proposée.</p>
            <p *ngIf="view.provenance.kind === 'DETERMINISTIC' && view.version.publicationStatus === 'PUBLISHED'">La version est publiée selon son statut serveur; aucune nouvelle demande de publication n’est proposée.</p>
          </div>
        </section>

        <section class="workspace-section execution-section" data-section="execution" [id]="'version-section-' + versionId + '-execution'">
          <button type="button" class="section-toggle" [attr.aria-expanded]="sectionOpen.execution" (click)="toggleSection('execution')"><span>{{ sectionOpen.execution ? '⌄' : '›' }}</span><strong>Exécutions Robot et rapports</strong><span class="section-status">{{ view.version.publicationStatus === 'PUBLISHED' ? 'Version publiée' : 'Non publiée' }}</span></button>
          <div class="section-content" [hidden]="!sectionOpen.execution">
            <app-version-execution-panel *ngIf="visited.execution && view.version.publicationStatus === 'PUBLISHED'"
              [projectId]="projectId" [scenarioId]="view.scenario.id" [versionId]="view.version.id" [readOnly]="!canExecute" />
            <p *ngIf="view.version.publicationStatus !== 'PUBLISHED'" class="workflow-note">L’historique et l’exécution D6 sont disponibles pour une version publiée. Aucun lancement n’est automatique.</p>
            <p *ngIf="view.version.publicationStatus === 'PUBLISHED' && !canExecute" class="workflow-note">Cette version est en lecture seule pour l’exécution; aucune commande de lancement n’est présentée.</p>
          </div>
        </section>
      </ng-container>
    </section>
  `,
  styles: [`
    :host{display:block}.workspace-context{margin:0 0 12px;color:#626262;font-size:13px;overflow-wrap:anywhere}.execution-section{border-top:3px solid var(--color-border-separator)!important;margin-top:24px!important}.workspace-section{margin-top:9px;border:1px solid var(--color-border-separator);border-radius:11px;background:var(--color-surface);overflow:hidden}.section-toggle{width:100%;display:flex;align-items:center;gap:10px;border:0;background:#fafafa;padding:12px 14px;text-align:left;color:inherit;font:inherit;cursor:pointer}.section-toggle>span:first-child{font-size:21px;line-height:1}.section-toggle strong{flex:1}.section-status{border-radius:999px;padding:4px 9px;background:#eee;font-size:11px;font-weight:700}.section-content{padding:14px;font-size:14px}.section-content[hidden]{display:none!important}
    .metadata{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:10px;margin:0 0 14px}.metadata dt{color:var(--color-text-secondary);font-size:12px}.metadata dd{margin:3px 0 0;overflow-wrap:anywhere}.source{max-height:380px;overflow:auto;white-space:pre-wrap}.description{white-space:pre-wrap}.evidence-row{display:grid;gap:5px;padding:10px 0;border-top:1px solid #e6e6e6;overflow-wrap:anywhere}.evidence-row code{white-space:normal;overflow-wrap:anywhere}
    details{margin-top:10px}ol{padding-left:22px}li+li{margin-top:5px}.workflow-note{color:var(--color-text-secondary)}.error{color:#ae371e}
    button:focus-visible,summary:focus-visible{outline:2px solid #111;outline-offset:3px}
    @media(max-width:600px){.metadata{grid-template-columns:1fr}.section-content{padding:11px}}
  `]
})
export class ScenarioWorkflowVersionWorkspaceComponent implements OnChanges, OnDestroy {
  @Input({ required: true }) projectId!: string;
  @Input({ required: true }) scenarioId!: string;
  @Input({ required: true }) versionId!: string;
  @Input() activeAction?: ScenarioWorkflowAction;
  @Output() versionRead = new EventEmitter<PersistedRobotScenarioVersion>();

  @Output() versionCreated = new EventEmitter<DraftFromPreviewReceipt>();
  reloadAfterEdit(): void { this.load(); }

  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly api = inject(RobotScenarioWorkflowApiService);
  private readonly destroy$ = new Subject<void>();
  private readonly scopeChanged$ = new Subject<void>();
  private generation = 0;
  view: VersionWorkspaceView = { kind: 'loading' };
  sectionOpen = { metadata: false, robot: false, audits: false, publication: false, execution: false };
  visited = { audits: false, publication: false, execution: false };
  publicationSession?: ScenarioPublicationSession;
  acceptPublicationSession(session: ScenarioPublicationSession): void {
    const generation = this.generation;
    // Child initialization can finish synchronously (cache or tests). Publish its session
    // after this change-detection pass, and never attach it to a later version scope.
    queueMicrotask(() => { if (generation === this.generation) this.publicationSession = session; });
  }
  refreshLifecycle(): void {
    if (this.view.kind !== 'ready') return;
    if (this.view.provenance.kind === 'DETERMINISTIC') this.publicationSession?.refresh();
    else this.load();
  }
  get lifecycleAudits(): ScenarioPreparationAudits | undefined {
    if (this.view.kind !== 'ready') return undefined;
    return this.view.provenance.kind === 'DETERMINISTIC'
      ? this.publicationSession?.loaded ? this.publicationSession.audits : undefined
      : this.view.historicalAudits.kind === 'AVAILABLE' ? this.view.historicalAudits.value : undefined;
  }
  get lifecycleOperation(): PublicationOperation | null | undefined {
    if (this.view.kind !== 'ready') return undefined;
    if (this.view.provenance.kind === 'DETERMINISTIC')
      return this.publicationSession?.loaded ? this.publicationSession.operation : undefined;
    return this.view.historicalOperation.kind === 'AVAILABLE' ? this.view.historicalOperation.value
      : this.view.historicalOperation.kind === 'NOT_FOUND' ? null : undefined;
  }
  get lifecycleLoading(): boolean {
    return this.view.kind === 'ready' && this.view.provenance.kind === 'DETERMINISTIC'
      && (!this.publicationSession || this.publicationSession.loading);
  }
  get lifecycleError(): string {
    if (this.view.kind !== 'ready') return '';
    if (this.view.provenance.kind === 'DETERMINISTIC') return this.publicationSession?.message ?? '';
    return [this.view.historicalAudits, this.view.historicalOperation]
      .filter((e): e is { kind: 'UNAVAILABLE'; message: string } => e.kind === 'UNAVAILABLE').map(e => e.message).join(' · ');
  }
  navigateToStep(step: LifecycleStepId): void {
    const section = step === 'design' ? 'metadata' : step === 'publication' ? 'publication' : 'audits';
    this.openSection(section);
    const generation = this.generation;
    setTimeout(() => {
      if (generation !== this.generation) return;
      const target = this.host.nativeElement.querySelector<HTMLElement>(`[data-lifecycle-target="${step}"]`)
        ?? this.host.nativeElement.querySelector<HTMLElement>(`[data-section="${section}"] > button`);
      target?.focus({ preventScroll: true });
      target?.scrollIntoView?.({ block: 'nearest', behavior: 'auto' });
    });
  }
  openSection(section: 'metadata' | 'audits' | 'publication'): void {
    this.sectionOpen = { ...this.sectionOpen, [section]: true };
    if (section !== 'metadata') this.visited = { ...this.visited, [section]: true };
  }
  get plan() { return this.view.kind === 'ready' ? persistedRobotPlan(this.view.version.robotPlanJson) : undefined; }
  get canReview(): boolean {
    return this.view.kind === 'ready' && this.view.provenance.kind === 'DETERMINISTIC'
      && this.view.version.publicationStatus === 'DRAFT' && this.view.scenario.status === 'ACTIVE';
  }
  get canExecute(): boolean {
    return this.view.kind === 'ready' && this.view.provenance.kind === 'DETERMINISTIC'
      && this.view.version.publicationStatus === 'PUBLISHED' && this.view.scenario.status === 'ACTIVE';
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['projectId'] || changes['scenarioId'] || changes['versionId']) this.load();
    if (changes['activeAction'] && this.activeAction && this.activeAction !== 'EDIT') {
      const section = this.activeAction === 'VALIDATION' ? 'audits'
        : this.activeAction === 'PUBLICATION' ? 'publication' : 'execution';
      this.sectionOpen = { ...this.sectionOpen, [section]: true };
      if (section === 'audits' || section === 'publication' || section === 'execution')
        this.visited = { ...this.visited, [section]: true };
    }
  }

  toggleSection(section: 'metadata' | 'robot' | 'audits' | 'publication' | 'execution'): void {
    const opening = !this.sectionOpen[section];
    this.sectionOpen = { ...this.sectionOpen, [section]: opening };
    if (opening && (section === 'audits' || section === 'publication' || section === 'execution'))
      this.visited = { ...this.visited, [section]: true };
  }

  acceptVersion(version: PersistedRobotScenarioVersion): void {
    if (this.view.kind !== 'ready' || version.id !== this.versionId || version.projectId !== this.projectId
      || version.scenarioId !== this.scenarioId) return;
    this.view = { ...this.view, version };
    this.versionRead.emit(version);
  }

  private load(): void {
    this.scopeChanged$.next();
    this.publicationSession = undefined;
    this.sectionOpen = { metadata: false, robot: false, audits: false, publication: false, execution: false };
    this.visited = { audits: false, publication: false, execution: false };
    const generation = ++this.generation;
    const { projectId, scenarioId, versionId } = this;
    this.view = { kind: 'loading' };
    forkJoin({ scenario: this.api.getScenario(projectId, scenarioId), version: this.api.getVersion(projectId, scenarioId, versionId),
      provenance: this.api.getProvenance(projectId, scenarioId, versionId) }).pipe(
      switchMap(base => {
        const audits$ = base.provenance.kind === 'HISTORICAL'
          ? this.optional(this.api.getPreparationAudits(projectId, scenarioId, versionId))
          : of({ kind: 'NOT_APPLICABLE' } as OptionalEvidence<ScenarioPreparationAudits>);
        const operation$ = base.provenance.kind === 'HISTORICAL'
          ? this.optional(this.api.getPublicationOperation(projectId, scenarioId, versionId), 'PUBLICATION_OPERATION_NOT_FOUND')
          : of({ kind: 'NOT_APPLICABLE' } as OptionalEvidence<PublicationOperation>);
        return forkJoin({ historicalAudits: audits$, historicalOperation: operation$ }).pipe(map(reads => ({ ...base, ...reads })));
      }),
      catchError((error: unknown) => of({ error })), takeUntil(this.scopeChanged$), takeUntil(this.destroy$)
    ).subscribe(result => {
      if (generation !== this.generation) return;
      if ('error' in result) { this.view = { kind: 'error', message: versionError(result.error) }; return; }
      const { scenario, version, provenance, historicalAudits, historicalOperation } = result;
      const plan = persistedRobotPlan(version.robotPlanJson);
      if (scenario.id !== scenarioId || scenario.projectId !== projectId || version.id !== versionId
        || version.scenarioId !== scenarioId || version.projectId !== projectId
        || !isScenarioVersionProvenance(provenance, projectId, scenarioId, versionId)
        || historicalAudits.kind === 'AVAILABLE' && !isPreparationAudits(historicalAudits.value, { projectId, scenarioId, versionId })
        || historicalOperation.kind === 'AVAILABLE' && !isPublicationOperation(historicalOperation.value, { projectId, scenarioId, versionId })
        || provenance.kind === 'DETERMINISTIC' && (!plan || !sameRobotPlan(plan, provenance.robotPlanAssembly.plan)
          || version.catalogConfigurationVersion !== provenance.robotPlanAssembly.catalogConfigurationVersion)) {
        this.view = { kind: 'error', message: 'Les données de version et de provenance reçues sont incohérentes. Aucune opération n’est autorisée.' };
        return;
      }
      this.view = { kind: 'ready', scenario, version, provenance, historicalAudits, historicalOperation };
    });
  }

  private optional<T>(source: Observable<T>, missingCode?: string): Observable<OptionalEvidence<T>> {
    return source.pipe(map(value => ({ kind: 'AVAILABLE', value }) as OptionalEvidence<T>), catchError((error: unknown) => of(
      error instanceof RobotWorkflowHttpError && error.status === 404 && error.code === missingCode
        ? { kind: 'NOT_FOUND' } as OptionalEvidence<T>
        : { kind: 'UNAVAILABLE', message: error instanceof RobotWorkflowHttpError
          ? `${error.code} (HTTP ${error.status})` : 'Erreur de lecture.' } as OptionalEvidence<T>
    )));
  }

  ngOnDestroy(): void { this.generation++; this.destroy$.next(); this.destroy$.complete(); }
}

function versionError(error: unknown): string {
  if (!(error instanceof RobotWorkflowHttpError)) return 'La version ne peut pas être chargée. Aucun résultat précédent n’est affiché.';
  if (error.status === 404) return 'Scénario ou version introuvable dans ce projet.';
  if (error.status === 401 || error.status === 403) return `Accès refusé (${error.code}, HTTP ${error.status}).`;
  if (error.code === 'SCENARIO_PROVENANCE_INTEGRITY_INVALID') return 'L’intégrité de la provenance est refusée par le serveur.';
  return `Lecture de la version ou de sa provenance indisponible (${error.code}, HTTP ${error.status}).`;
}
