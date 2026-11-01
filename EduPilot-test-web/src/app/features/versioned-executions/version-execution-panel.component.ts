import { SecurityActionDirective } from '../../shared/ui/security-action.directive';
import { FrenchDatePipe } from '../../shared/ui/french-date.pipe';
import { CommonModule } from '@angular/common';
import { Component, Input, OnChanges, OnDestroy, OnInit, SimpleChanges, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Subject, Subscription, takeUntil } from 'rxjs';
import { TestEnvironment, TestProject } from '../../core/models/project.models';
import { VersionedRobotExecution } from '../../core/models/versioned-robot-execution.models';
import { ProjectContextService } from '../../core/services/project-context.service';
import { TestProjectService } from '../../core/services/test-project.service';
import { VersionedRobotExecutionApiService } from '../../core/services/versioned-robot-execution-api.service';
import { RobotWorkflowHttpError } from '../../core/services/robot-workflow-http';
import { ExecutionTrackingService, executionIsActive } from './execution-tracking.service';
import { executionError } from './execution-feedback';

@Component({
  selector: 'app-version-execution-panel', standalone: true, imports: [SecurityActionDirective, CommonModule, FrenchDatePipe, RouterLink],
  template: `
    <section class="glass-panel" [attr.aria-labelledby]="'run-title-' + versionId">
      <h3 [id]="'run-title-' + versionId">Exécutions vérifiées</h3>
      <p>Une exécution ne démarre qu’après confirmation. L’admissibilité est revérifiée par le serveur.</p>
      <p *ngIf="loading" role="status">Chargement des environnements et des exécutions…</p>
      <p *ngIf="error" role="alert" class="error">{{ error }}</p>
      <p *ngIf="notice" role="status">{{ notice }}</p>
      <p *ngIf="trackingNotice" role="status">{{ trackingNotice }}</p>
      <p *ngIf="readOnly">Consultation en lecture seule : cette version n’est pas admissible à un lancement depuis cet espace.</p>
      <ng-container *ngIf="!loading && !readOnly">
        <label [attr.for]="'run-environment-' + versionId">Environnement actif</label>
        <select [id]="'run-environment-' + versionId" [value]="environmentId" (change)="selectEnvironment($any($event.target).value)" [disabled]="busy">
          <option value="">Choisir un environnement</option>
          <option *ngFor="let environment of environments" [value]="environment.id">{{ environment.name }} ({{ environment.code }})</option>
        </select>
        <label class="confirm"><input type="checkbox" [checked]="confirmed" (change)="confirmed=$any($event.target).checked" [disabled]="busy"> Je confirme le lancement de cette exécution Robot.</label>
        <button type="button" class="primary-button" [class.is-loading]="busy" (click)="start()" [disabled]="!canStart" eduPilotAction="TEST_EXECUTE" [securityProject]="projectId">Lancer l’exécution vérifiée</button>
        <button *ngIf="ambiguous" type="button" class="secondary-button" (click)="retrySameIntent()" [disabled]="busy" eduPilotAction="TEST_EXECUTE" [securityProject]="projectId">Réessayer explicitement la même demande</button>
      </ng-container>
      <h4>Exécutions de cette version</h4>
      <div *ngIf="latestExecution as latest" class="latest-version-execution">
        <span>Dernière exécution</span><strong class="execution-status" [attr.data-status]="latest.status">{{ latest.status }}</strong>
        <a class="secondary-button" [routerLink]="['/execution-history', latest.id]" [queryParams]="{projectId: projectId, scenarioId: scenarioId, versionId: versionId}">Détail et rapports</a>
        <small>{{ latest.id }} — {{ latest.status }}</small>
        <p *ngIf="latest.status === 'UNKNOWN'">Le serveur ne confirme pas le résultat de cette exécution.</p>
      </div>
      <ul><li *ngFor="let execution of executions">
        <a [routerLink]="['/execution-history', execution.id]" [queryParams]="{projectId: projectId, scenarioId: scenarioId, versionId: versionId}">{{ execution.id }} — {{ execution.status }} — {{ execution.queuedAt | frenchDate }}</a>
      </li></ul>
      <a class="secondary-button history-link" [routerLink]="['/execution-history']" [queryParams]="{projectId: projectId, scenarioId: scenarioId, versionId: versionId}">Historique de cette version</a>
      <p *ngIf="!executions.length && !loading && !error">Aucune exécution enregistrée pour cette version.</p>
    </section>
  `,
  styles: [`
    :host{display:block}section{padding:20px}h3{margin-top:0}p{color:var(--color-text-secondary);line-height:1.5}select{display:block;width:min(100%,380px);border:1px solid var(--color-border-separator);border-radius:10px;background:var(--color-surface);color:var(--color-text-primary);padding:10px;margin:8px 0 14px}.primary-button,.secondary-button{margin:6px 8px 6px 0}.confirm{display:block;margin:12px 0;font-size:14px}.error{color:var(--color-status-danger-text)}
    .latest-version-execution{display:flex;align-items:center;gap:10px;flex-wrap:wrap;padding:14px;margin:12px 0;border:1px solid var(--color-border-separator);border-radius:12px;background:var(--color-bg-app)}.latest-version-execution>span{font-size:13px;color:var(--color-text-secondary)}.latest-version-execution small,.latest-version-execution p{flex-basis:100%;margin:0;overflow-wrap:anywhere}.execution-status{border-radius:999px;background:var(--color-bg-app);color:var(--color-text-secondary);padding:5px 10px;font-size:12px}.execution-status[data-status=PASSED]{background:var(--color-status-success-bg);color:var(--color-status-success-text)}.execution-status[data-status=UNKNOWN]{background:var(--color-status-warning-bg);color:var(--color-status-warning-text)}.execution-status[data-status=FAILED],.execution-status[data-status=ERROR],.execution-status[data-status=TIMED_OUT]{background:var(--color-status-danger-bg);color:var(--color-status-danger-text)}
    ul{list-style:none;padding:0}li{padding:10px 0;border-bottom:1px solid var(--color-border-separator)}li a{color:var(--color-accent-indigo);overflow-wrap:anywhere;font-size:13px;text-underline-offset:3px}a:focus-visible,select:focus-visible,input:focus-visible{outline:2px solid var(--color-accent-indigo);outline-offset:3px}@media(max-width:600px){section{padding:14px}.latest-version-execution .secondary-button{width:100%}}
  `]
})
export class VersionExecutionPanelComponent implements OnInit, OnChanges, OnDestroy {
  @Input({ required: true }) projectId!: string;
  @Input({ required: true }) scenarioId!: string;
  @Input({ required: true }) versionId!: string;
  @Input() readOnly = false;
  private readonly projects = inject(TestProjectService);
  private readonly context = inject(ProjectContextService);
  private readonly api = inject(VersionedRobotExecutionApiService);
  private readonly tracker = inject(ExecutionTrackingService);
  private readonly tracking = new Map<string, Subscription>();
  private readonly destroy$ = new Subject<void>();
  private generation = 0;
  private initialized = false;
  private intentKey: string | undefined;
  environments: TestEnvironment[] = [];
  executions: VersionedRobotExecution[] = [];
  environmentId = '';
  loading = true;
  busy = false;
  confirmed = false;
  ambiguous = false;
  error = '';
  notice = '';
  trackingNotice = '';
  get latestExecution(): VersionedRobotExecution | undefined {
    return this.executions.reduce<VersionedRobotExecution | undefined>((latest, row) =>
      !latest || Date.parse(row.queuedAt) > Date.parse(latest.queuedAt) ? row : latest, undefined);
  }
  get canStart(): boolean { return !this.readOnly && !!this.environmentId && this.confirmed && !this.busy && !this.ambiguous; }

  ngOnInit(): void {
    this.initialized = true;
    this.context.project$.pipe(takeUntil(this.destroy$)).subscribe(project => this.loadScope(project));
  }
  ngOnChanges(changes: SimpleChanges): void {
    if (this.initialized && (changes['projectId'] || changes['scenarioId'] || changes['versionId']))
      this.loadScope(this.context.project$.value);
  }
  private loadScope(project: TestProject | undefined): void {
      this.stopTracking();this.trackingNotice='';
      const generation = ++this.generation;
      this.environments = []; this.executions = []; this.environmentId = ''; this.confirmed = false;
      this.error = ''; this.notice = ''; this.loading = true; this.busy = false; this.intentKey = undefined; this.ambiguous = false;
      if (!project || project.id !== this.projectId) { this.loading = false; this.error = 'Le projet actif ne correspond pas à cette version.'; return; }
      if (!this.readOnly) this.projects.listEnvironments(project.id).pipe(takeUntil(this.destroy$)).subscribe({
        next: rows => {
          if (generation !== this.generation || this.projectId !== this.context.project$.value?.id) return;
          this.environments = rows.filter(row => row.projectId === project.id && row.active);
          // Execution requires a choice made in this panel. Never inherit a global or
          // historical environment selection, even when it belongs to this project.
          this.environmentId = '';
          this.loading = false;
          if (!this.environments.length) this.error = 'Aucun environnement actif n’est disponible pour ce projet.';
        }, error: () => { if (generation === this.generation) { this.loading = false; this.error = 'Les environnements sont indisponibles.'; } }
      });
      this.api.listForScenario(project.id, this.scenarioId).pipe(takeUntil(this.destroy$)).subscribe({
        next: rows => { if (generation === this.generation && project.id === this.context.project$.value?.id) {
          this.executions = rows.filter(row => row.projectId === project.id && row.scenarioVersionId === this.versionId);
          if (!this.readOnly) this.executions.forEach(execution => this.track(execution, generation));
          if (this.readOnly) this.loading = false;
        } },
        error: () => { if (generation === this.generation) { this.error = 'La liste des exécutions est indisponible.'; if (this.readOnly) this.loading = false; } }
      });
  }
  selectEnvironment(id: string): void {
    this.environmentId = this.environments.some(item => item.id === id) ? id : '';
    this.intentKey = undefined; this.ambiguous = false; this.confirmed = false; this.notice = '';
  }
  start(): void { if (this.canStart) this.submit(); }
  retrySameIntent(): void { if (!this.busy && this.ambiguous && this.intentKey) this.submit(); }
  private submit(): void {
    if (!this.intentKey) this.intentKey = globalThis.crypto?.randomUUID?.() ?? `${Date.now()}-${Math.random().toString(16).slice(2)}`;
    const key = this.intentKey, projectId = this.projectId, generation = this.generation;
    this.busy = true; this.error = ''; this.notice = '';
    this.api.start(projectId, this.scenarioId, this.versionId, { environmentId: this.environmentId, idempotencyKey: key })
      .pipe(takeUntil(this.destroy$)).subscribe({
        next: execution => {
          if (generation !== this.generation || projectId !== this.context.project$.value?.id) return;
          if (execution.projectId !== projectId || execution.scenarioVersionId !== this.versionId || execution.environmentId !== this.environmentId) {
            this.busy = false; this.ambiguous = true; this.error = 'Le reçu ne correspond pas à la demande. Aucun démarrage n’est confirmé.'; return;
          }
          this.busy = false; this.ambiguous = false; this.intentKey = undefined; this.confirmed = false;
          this.executions = [execution, ...this.executions.filter(item => item.id !== execution.id)];
          this.notice = `Reçu serveur reçu : ${execution.id} — ${execution.status}.`;
          this.track(execution, generation);
        },
        error: (cause: unknown) => {
          if (generation !== this.generation) return;
          this.busy = false; this.ambiguous = true;
          this.error = cause instanceof RobotWorkflowHttpError && cause.status !== 0
            ? [502, 503, 504].includes(cause.status)
              ? `Résultat incertain (${cause.code}, HTTP ${cause.status}) : aucun reçu de démarrage. Aucune nouvelle exécution n’a été lancée automatiquement.`
              : `Le serveur n’a pas confirmé le démarrage (${cause.code}, HTTP ${cause.status}). Répéter explicitement la même demande réutilisera sa clé.`
            : 'Aucun reçu reçu : le résultat est incertain. Aucune nouvelle exécution n’a été lancée automatiquement.';
          // Refresh only the persisted list; without a receipt the candidate cannot be
          // attributed to this idempotency key, so it is never reported as this start.
          this.api.listForScenario(projectId, this.scenarioId).pipe(takeUntil(this.destroy$)).subscribe({
            next: rows => { if (generation === this.generation && projectId === this.context.project$.value?.id)
              this.executions = rows.filter(row => row.projectId === projectId && row.scenarioVersionId === this.versionId); }
          });
        }
      });
  }
  private track(execution: VersionedRobotExecution, generation: number): void {
    if (!executionIsActive(execution) || this.tracking.has(execution.id)) return;
    this.tracking.set(execution.id, this.tracker.watch(execution).subscribe({
      next: value => {
        if (generation !== this.generation) return;
        this.executions = this.executions.map(row => row.id === value.id ? value : row);
      },
      error: (cause: unknown) => {
        if (generation === this.generation) this.trackingNotice = `Suivi arrêté pour ${execution.id} : ${executionError(cause)} Consultez le détail pour actualiser manuellement.`;
      },
      complete: () => {
        if (generation === this.generation && this.executions.some(row => row.id === execution.id && executionIsActive(row)))
          this.trackingNotice = 'La limite du suivi automatique est atteinte. Consultez le détail pour actualiser manuellement.';
      }
    }));
  }
  private stopTracking(): void { this.tracking.forEach(subscription => subscription.unsubscribe());this.tracking.clear(); }
  ngOnDestroy(): void { this.generation++; this.stopTracking(); this.destroy$.next(); this.destroy$.complete(); }
}
