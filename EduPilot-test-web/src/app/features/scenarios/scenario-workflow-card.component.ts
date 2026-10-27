import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, OnChanges, Output, SimpleChanges, inject } from '@angular/core';
import { ScenarioWorkflowAction, ScenarioWorkflowDetails, ScenarioWorkflowItem } from './scenario-workflow-center.models';
import { ScenarioWorkflowCenterService } from './scenario-workflow-center.service';
import { ScenarioWorkflowVersionWorkspaceComponent } from './scenario-workflow-version-workspace.component';
import { PersistedRobotScenarioVersion, PersistedRobotScenarioVersionSummary } from '../../core/models/persisted-robot-scenario.models';

@Component({
  selector: 'app-scenario-workflow-card', standalone: true, imports: [CommonModule, ScenarioWorkflowVersionWorkspaceComponent],
  template: `
    <article class="scenario-card" [class.expanded]="expanded">
      <button class="card-heading" type="button" [attr.aria-expanded]="expanded"
        [attr.aria-controls]="'workflow-' + item.scenario.id" (click)="toggle.emit(item)">
        <span class="chevron" aria-hidden="true">{{ expanded ? '⌄' : '›' }}</span>
        <span class="heading-copy">
          <strong class="scenario-name">{{ item.scenario.businessName }}</strong>
          <span class="scenario-meta">
            {{ currentVersion ? 'V' + currentVersion.versionNumber : versionUnavailable ? 'Version inconnue' : 'Aucune version' }}
            · {{ creationMode }} · {{ currentStage }}
          </span>
        </span>
        <span class="status-pill" [attr.data-tone]="statusTone">{{ statusLabel }}</span>
      </button>
      <section class="workflow" [hidden]="!expanded" [id]="'workflow-' + item.scenario.id" aria-label="Étapes du workflow">
        <section class="versions" aria-label="Versions du scénario">
          <button type="button" class="versions-toggle" [attr.aria-expanded]="versionsOpen"
            [attr.aria-controls]="'versions-' + item.scenario.id" (click)="versionsOpen = !versionsOpen">
            <span aria-hidden="true">{{ versionsOpen ? '⌄' : '›' }}</span><strong>Versions du scénario</strong>
            <span class="version-count">{{ item.versions === null ? 'Indisponible' : item.versions.length }}</span>
          </button>
          <div class="version-list" [hidden]="!versionsOpen" [id]="'versions-' + item.scenario.id">
            <p *ngIf="item.versions === null" class="read-state" role="status">L’historique des versions est indisponible.</p>
            <p *ngIf="item.versions?.length === 0" class="read-state">Aucune version persistée.</p>
            <article *ngFor="let version of orderedVersions; trackBy: trackVersion" class="version-card"
              [class.selected]="selectedVersionId === version.id" [attr.data-version-id]="version.id">
              <button type="button" class="version-row" [attr.aria-expanded]="isVersionExpanded(version.id)"
                [attr.aria-controls]="'version-workflow-' + version.id" (click)="toggleVersion(version)">
                <span aria-hidden="true" class="version-chevron">{{ isVersionExpanded(version.id) ? '⌄' : '›' }}</span>
                <span class="version-title"><strong>Version scénario V{{ version.versionNumber }}</strong>
                  <small>{{ version.createdAt | date:'short' }} · Catalogue V{{ version.catalogConfigurationVersion }}</small></span>
                <span class="version-status" [attr.data-status]="version.publicationStatus">{{ version.publicationStatus }}</span>
                <span class="version-details-label">{{ isVersionExpanded(version.id) ? 'Masquer les détails' : 'Détails' }}</span>
              </button>
              <div class="version-workflow" [hidden]="!isVersionExpanded(version.id)" [id]="'version-workflow-' + version.id">
                <p *ngIf="version.publishedAt" class="published-date">Publiée {{ version.publishedAt | date:'short' }}</p>
                <app-scenario-workflow-version-workspace *ngIf="hasVisitedVersion(version.id)"
                  [projectId]="item.scenario.projectId" [scenarioId]="item.scenario.id" [versionId]="version.id"
                  [activeAction]="activeAction(version)"
                  (versionRead)="versionRead.emit($event)" />
              </div>
            </article>
          </div>
        </section>
        <p *ngIf="detailsLoading" class="read-state" role="status">Lecture des preuves de workflow…</p>
        <p *ngIf="!details && !detailsLoading" class="read-state">Les preuves détaillées ne sont pas disponibles.</p>
        <section *ngIf="details" class="lifecycle" aria-label="Cycle de vie du scénario">
          <button type="button" class="lifecycle-toggle" [attr.aria-expanded]="lifecycleOpen"
            [attr.aria-controls]="'lifecycle-steps-' + item.scenario.id" (click)="lifecycleOpen = !lifecycleOpen">
            <span class="lifecycle-chevron" aria-hidden="true">{{ lifecycleOpen ? '⌄' : '›' }}</span>
            <strong>Cycle de vie du scénario</strong>
            <span class="lifecycle-current">{{ details.currentStage }}</span>
          </button>
          <ol *ngIf="details" class="steps" [hidden]="!lifecycleOpen" [id]="'lifecycle-steps-' + item.scenario.id">
            <li *ngFor="let step of details.steps" [attr.data-state]="step.state">
              <span class="step-icon" aria-hidden="true">{{ icon(step.state) }}</span>
              <span class="step-content">
                <strong>{{ step.label }}</strong>
                <span>{{ step.detail }}</span>
                <time *ngIf="step.date" [attr.datetime]="step.date">{{ step.date | date:'medium' }}</time>
                <span *ngIf="step.diagnostic" class="diagnostic">{{ step.diagnostic }}</span>
                <button *ngIf="step.action" type="button" class="step-action" (click)="openAction($event, step.action)">
                  {{ actionLabel(step.action) }}
                </button>
              </span>
            </li>
          </ol>
        </section>
      </section>
    </article>
  `,
  styles: [`
    :host{display:block}.scenario-card{border:1px solid #dedede;border-radius:15px;background:#fff;overflow:hidden}
    .card-heading{width:100%;min-height:68px;display:flex;align-items:center;gap:14px;padding:15px 18px;border:0;background:transparent;text-align:left;color:inherit;cursor:pointer}
    .card-heading:hover{background:#fafafa}.card-heading:focus-visible{outline:2px solid #171717;outline-offset:-3px}
    .chevron{width:10px;flex:0 0 10px;font-size:24px;line-height:1}.heading-copy{display:grid;gap:5px;min-width:0;flex:1}
    .scenario-name{overflow-wrap:anywhere;font-size:15px}.scenario-meta{color:#696969;font-size:13px}
    .status-pill{flex:none;border-radius:999px;padding:5px 10px;background:#f1f1f1;color:#3d3d3d;font-size:12px;font-weight:700;white-space:nowrap}
    .status-pill[data-tone=success]{background:#ddf5e7;color:#087a3c}.status-pill[data-tone=danger]{background:#ffe5dc;color:#bd421b}
    .status-pill[data-tone=warning]{background:#fff0cc;color:#805300}.status-pill[data-tone=info]{background:#e8edf7;color:#34486f}
    .workflow{border-top:1px solid #ececec;padding:20px 18px 18px}.read-state{margin:0;color:#646464;font-size:14px}
    .versions{margin-bottom:20px;border:1px solid #e5e5e5;border-radius:12px;overflow:hidden}.versions-toggle{width:100%;display:flex;align-items:center;gap:10px;border:0;background:#fafafa;padding:12px 14px;text-align:left;color:inherit;font:inherit;cursor:pointer}.versions-toggle>span:first-child{font-size:21px;line-height:1}.version-count{margin-left:auto;color:#666;font-size:13px}.version-list{display:grid;gap:8px;padding:8px;background:#fafafa}.version-list[hidden],.workflow[hidden],.version-workflow[hidden]{display:none!important}.version-card{border:1px solid #e2e2e2;border-radius:11px;background:#fff;overflow:hidden}.version-card.selected{border-color:#aaa}.version-row{width:100%;display:grid;grid-template-columns:18px minmax(0,1fr) auto;align-items:center;gap:7px 10px;padding:12px;border:0;background:#fff;text-align:left;color:inherit;font:inherit;cursor:pointer}.version-row:hover{background:#fafafa}.version-chevron{font-size:20px;line-height:1}.version-title{display:grid;gap:3px}.version-title small,.published-date{color:#686868;font-size:12px}.version-details-label{grid-column:2;font-size:12px;color:#555}.version-status{border-radius:999px;background:#eee;padding:4px 9px;font-size:11px;font-weight:700}.version-status[data-status=PUBLISHED]{background:#ddf5e7;color:#087a3c}.version-status[data-status=DRAFT]{background:#fff0cc;color:#805300}.version-workflow{padding:14px;border-top:1px solid #eee}.published-date{margin:0 0 12px}
    .lifecycle{margin:0 0 18px;border:1px solid #e5e5e5;border-radius:12px;overflow:hidden;background:#fff}.lifecycle-toggle{width:100%;min-height:50px;display:flex;align-items:center;gap:10px;padding:12px 14px;border:0;background:#fafafa;text-align:left;color:inherit;font:inherit;cursor:pointer}.lifecycle-toggle:hover{background:#f5f5f5}.lifecycle-toggle:focus-visible{outline:2px solid #171717;outline-offset:-3px}.lifecycle-chevron{width:12px;flex:none;font-size:21px;line-height:1}.lifecycle-current{margin-left:auto;color:#666;font-size:13px;font-weight:500}.lifecycle .steps{padding:16px 14px}.lifecycle .steps[hidden]{display:none!important}
    .steps{list-style:none;padding:0;margin:0;display:grid;gap:15px}.steps li{display:grid;grid-template-columns:18px minmax(0,1fr);align-items:start;gap:10px}
    .step-icon{display:grid;place-items:center;width:17px;height:17px;border:1px solid #a9a9a9;border-radius:50%;color:#777;font-size:11px;line-height:1}
    li[data-state=COMPLETED] .step-icon{border-color:#07853e;color:#07853e}li[data-state=BLOCKED] .step-icon{border-color:#cf4d22;color:#cf4d22}
    li[data-state=IN_PROGRESS] .step-icon{border-color:#a67700;color:#a67700}.step-content{display:grid;gap:4px;font-size:14px}
    .step-content>span{color:#686868;line-height:1.4}.step-content time{color:#777;font-size:12px}.step-content .diagnostic{color:#b43e1d;font-size:13px}
    .step-action{justify-self:start;margin-top:4px;border:1px solid #d0d0d0;border-radius:999px;background:#fff;padding:6px 11px;color:#222;font:inherit;font-size:13px;cursor:pointer}
    .step-action:hover{background:#f5f5f5}.step-action:focus-visible,.versions-toggle:focus-visible,.version-row:focus-visible{outline:2px solid #171717;outline-offset:-2px}
    @media(max-width:600px){.card-heading{gap:9px;padding:13px}.scenario-meta{line-height:1.35}.status-pill{padding:4px 7px;font-size:11px}}
  `]
})
export class ScenarioWorkflowCardComponent implements OnChanges {
  @Input({ required: true }) item!: ScenarioWorkflowItem;
  @Input() expanded = false;
  @Input() details?: ScenarioWorkflowDetails;
  @Input() detailsLoading = false;
  @Input() selectedVersionId?: string;
  @Output() toggle = new EventEmitter<ScenarioWorkflowItem>();
  @Output() action = new EventEmitter<ScenarioWorkflowAction>();
  @Output() selectVersion = new EventEmitter<string>();
  @Output() versionRead = new EventEmitter<PersistedRobotScenarioVersion>();
  versionsOpen = true;
  lifecycleOpen = false;
  private expandedVersions = new Set<string>();
  private visitedVersions = new Set<string>();
  private readonly activeActions: Record<string, ScenarioWorkflowAction> = {};
  private readonly workflow = inject(ScenarioWorkflowCenterService);

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['selectedVersionId'] && this.selectedVersionId
      && changes['selectedVersionId'].previousValue !== this.selectedVersionId) {
      this.expandedVersions = new Set(this.expandedVersions).add(this.selectedVersionId);
      this.visitedVersions = new Set(this.visitedVersions).add(this.selectedVersionId);
    }
  }

  get currentVersion() { return this.workflow.currentVersion(this.item); }
  get versionUnavailable(): boolean { return this.item.versions === null; }
  get latestExecution() { return this.workflow.latestExecution(this.item); }
  get orderedVersions() { return [...(this.item.versions ?? [])].sort((a, b) => b.versionNumber - a.versionNumber); }
  trackVersion(_index: number, version: PersistedRobotScenarioVersionSummary): string { return version.id; }
  isVersionExpanded(versionId: string): boolean { return this.expandedVersions.has(versionId); }
  hasVisitedVersion(versionId: string): boolean { return this.visitedVersions.has(versionId); }
  activeAction(version: PersistedRobotScenarioVersionSummary): ScenarioWorkflowAction {
    return this.activeActions[version.id] ?? (version.publicationStatus === 'PUBLISHED' ? 'EXECUTION' : 'VALIDATION');
  }
  toggleVersion(version: PersistedRobotScenarioVersionSummary): void {
    if (this.isVersionExpanded(version.id)) { this.expandedVersions.delete(version.id); this.expandedVersions = new Set(this.expandedVersions); return; }
    this.expandedVersions = new Set(this.expandedVersions).add(version.id);
    this.visitedVersions = new Set(this.visitedVersions).add(version.id);
    this.selectVersion.emit(version.id);
  }
  get creationMode(): string { return this.details?.creationMode ?? 'Mode non communiqué'; }
  get currentStage(): string {
    if (this.details) return this.details.currentStage;
    const status = this.latestExecution?.status;
    if (status === 'STARTING' || status === 'QUEUED' || status === 'RUNNING') return 'Exécution en cours';
    if (status === 'UNKNOWN') return 'Exécution ambiguë';
    if (status) return 'Exécution terminée';
    if (this.currentVersion?.publicationStatus === 'PUBLISHED') return 'Publiée · aucune exécution';
    if (this.currentVersion?.publicationStatus === 'DRAFT') return 'Brouillon · workflow à lire';
    return 'Progression inconnue';
  }
  get statusLabel(): string {
    return this.latestExecution?.status ?? this.currentVersion?.publicationStatus ??
      (this.item.versions === null || this.item.executions === null ? 'INCONNU' : this.item.scenario.status);
  }
  get statusTone(): string {
    const status = this.statusLabel;
    if (status === 'PASSED' || status === 'PUBLISHED') return 'success';
    if (status === 'FAILED' || status === 'ERROR' || status === 'TIMED_OUT') return 'danger';
    if (status === 'UNKNOWN' || status === 'INCONNU') return 'warning';
    if (status === 'RUNNING' || status === 'QUEUED' || status === 'STARTING') return 'info';
    return 'neutral';
  }
  icon(state: string): string {
    switch (state) {
      case 'COMPLETED': return '✓';
      case 'IN_PROGRESS': return '◷';
      case 'BLOCKED': return '!';
      case 'NOT_STARTED': return '·';
      case 'NOT_APPLICABLE': return '—';
      default: return '?';
    }
  }
  actionLabel(action: ScenarioWorkflowAction): string {
    return action === 'VALIDATION' ? 'Ouvrir la validation métier'
      : action === 'PUBLICATION' ? 'Ouvrir la préparation et publication'
      : 'Ouvrir l’exécution D6';
  }
  openAction(event: Event, action: ScenarioWorkflowAction): void {
    event.stopPropagation();
    const version = this.item.versions?.find(item => item.id === this.selectedVersionId) ?? this.currentVersion;
    if (version) {
      this.activeActions[version.id] = action;
      this.expandedVersions = new Set(this.expandedVersions).add(version.id);
      this.visitedVersions = new Set(this.visitedVersions).add(version.id);
    }
    this.action.emit(action);
  }
}
