import { DraftFromPreviewReceipt } from '../../core/models/robot-scenario-workflow.models';
import { SecurityContextService } from '../../core/services/security-context.service';
import { ScenarioArchiveActionComponent } from './scenario-archive-action.component';
import { DeletionOptions } from '../../shared/ui/deletion.service';
import { DeleteIconComponent } from '../../shared/ui/delete-icon.component';
import { FrenchDatePipe } from '../../shared/ui/french-date.pipe';
import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, OnChanges, Output, SimpleChanges, inject } from '@angular/core';
import { ScenarioWorkflowAction, ScenarioWorkflowItem } from './scenario-workflow-center.models';
import { ScenarioWorkflowCenterService } from './scenario-workflow-center.service';
import { ScenarioWorkflowVersionWorkspaceComponent } from './scenario-workflow-version-workspace.component';
import { PersistedRobotScenarioVersion, PersistedRobotScenarioVersionSummary } from '../../core/models/persisted-robot-scenario.models';

@Component({
  selector: 'app-scenario-workflow-card', standalone: true, imports: [ScenarioArchiveActionComponent, DeleteIconComponent, CommonModule, FrenchDatePipe, ScenarioWorkflowVersionWorkspaceComponent],
  template: `
    <article class="scenario-card" [class.expanded]="expanded">
      <div class="scenario-heading">
      <button class="card-heading" type="button" [attr.aria-expanded]="expanded"
        [attr.aria-controls]="'workflow-' + item.scenario.id" (click)="toggle.emit(item)">
        <span class="chevron" aria-hidden="true">{{ expanded ? '⌄' : '›' }}</span>
        <span class="heading-copy">
          <strong class="scenario-name">{{ item.scenario.businessName }}</strong>
          <span class="scenario-meta">
            {{ currentVersion ? 'V' + currentVersion.versionNumber : versionUnavailable ? 'Version inconnue' : 'Aucune version' }}
            · Cycle de vie indépendant par version
          </span>
        </span>
        <span class="status-pill" [attr.data-tone]="statusTone">{{ statusLabel }}</span>
      </button>
      <button *ngIf="finalizableVersion as draft" type="button" class="finalize-button"
        [attr.aria-label]="'Finaliser ' + item.scenario.businessName + ', version V' + draft.versionNumber"
        (click)="finalize.emit(draft.id)">Finaliser</button>
      <app-delete-icon [target]="{projectId: item.scenario.projectId, type: 'SCENARIO', itemId: item.scenario.id}"
        [projectName]="item.scenario.businessName" actionLabel="Supprimer définitivement ce brouillon" [revision]="item.scenario.updatedAt"
        (deleted)="removed.emit()" (checked)="deletionOptions = $event" (checkFailed)="deletionOptions = undefined" />
      <app-scenario-archive-action *ngIf="deletionOptions?.archivable && item.scenario.status === 'ACTIVE'"
        [target]="{projectId: item.scenario.projectId, type: 'SCENARIO', itemId: item.scenario.id}"
        [name]="item.scenario.businessName" (checked)="deletionOptions = $event" (archived)="archived.emit()" />
      </div>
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
              <div class="version-heading">
              <button type="button" class="version-row" [attr.aria-expanded]="isVersionExpanded(version.id)"
                [attr.aria-controls]="'version-workflow-' + version.id" (click)="toggleVersion(version)">
                <span aria-hidden="true" class="version-chevron">{{ isVersionExpanded(version.id) ? '⌄' : '›' }}</span>
                <span class="version-title"><strong>Version scénario V{{ version.versionNumber }}</strong>
                  <small>{{ version.createdAt | frenchDate }} · Catalogue V{{ version.catalogConfigurationVersion }}</small></span>
                <span class="version-status" [attr.data-status]="version.publicationStatus">{{ version.publicationStatus }}</span>
                <span class="version-details-label">{{ isVersionExpanded(version.id) ? 'Masquer les détails' : 'Détails' }}</span>
              </button>
              <app-delete-icon [target]="{projectId: item.scenario.projectId, type: 'VERSION', parentId: item.scenario.id, itemId: version.id}"
                [projectName]="'Version V' + version.versionNumber" actionLabel="Supprimer définitivement ce brouillon" [revision]="version.publicationStatus"
                (deleted)="removed.emit()" />
              </div>
              <div class="version-workflow" [hidden]="!isVersionExpanded(version.id)" [id]="'version-workflow-' + version.id">
                <p *ngIf="version.publishedAt" class="published-date">Publiée {{ version.publishedAt | frenchDate }}</p>
                <app-scenario-workflow-version-workspace *ngIf="hasVisitedVersion(version.id)"
                  [projectId]="item.scenario.projectId" [scenarioId]="item.scenario.id" [versionId]="version.id"
                  [activeAction]="activeAction(version)"
                  (versionRead)="versionRead.emit($event)" (versionCreated)="versionCreated.emit($event)" />
              </div>
            </article>
          </div>
        </section>

      </section>
    </article>
  `,
  styles: [`
    :host{display:block}.scenario-card{border:1px solid #dedede;border-radius:15px;background:#fff;overflow:visible}
    .scenario-heading,.version-heading{display:flex;align-items:center;gap:8px;padding-right:12px}.scenario-heading>.card-heading,.version-heading>.version-row{min-width:0;flex:1}.card-heading{width:100%;min-height:68px;display:flex;align-items:center;gap:14px;padding:15px 18px;border:0;background:transparent;text-align:left;color:inherit;cursor:pointer}
    .card-heading:hover{background:#fafafa}.card-heading:focus-visible{outline:2px solid #171717;outline-offset:-3px}
    .chevron{width:10px;flex:0 0 10px;font-size:24px;line-height:1}.heading-copy{display:grid;gap:5px;min-width:0;flex:1}
    .scenario-name{overflow-wrap:anywhere;font-size:15px}.scenario-meta{color:#696969;font-size:13px}
    .status-pill{flex:none;border-radius:999px;padding:5px 10px;background:#f1f1f1;color:#3d3d3d;font-size:12px;font-weight:700;white-space:nowrap}
    .status-pill[data-tone=success]{background:var(--color-status-success-bg);color:var(--color-status-success-text)}.status-pill[data-tone=danger]{background:#ffe5dc;color:#bd421b}
    .status-pill[data-tone=warning]{background:var(--color-status-warning-bg);color:var(--color-status-warning-text)}.status-pill[data-tone=info]{background:#e8edf7;color:#34486f}
    .workflow{border-top:1px solid #ececec;padding:20px 18px 18px}.read-state{margin:0;color:#646464;font-size:14px}
    .versions{margin-bottom:20px;border:1px solid #e5e5e5;border-radius:12px;overflow:visible}.versions-toggle{width:100%;display:flex;align-items:center;gap:10px;border:0;background:#fafafa;padding:12px 14px;text-align:left;color:inherit;font:inherit;cursor:pointer}.versions-toggle>span:first-child{font-size:21px;line-height:1}.version-count{margin-left:auto;color:#666;font-size:13px}.version-list{display:grid;grid-template-columns:minmax(0,1fr);gap:8px;padding:8px;background:#fafafa}.version-list[hidden],.workflow[hidden],.version-workflow[hidden]{display:none!important}.version-card{border:1px solid var(--color-border-separator);border-radius:11px;background:#fff;overflow:visible}.version-card.selected{border-color:var(--color-accent-indigo)}.version-row{width:100%;display:grid;grid-template-columns:18px minmax(0,1fr) auto;align-items:center;gap:7px 10px;padding:12px;border:0;background:#fff;text-align:left;color:inherit;font:inherit;cursor:pointer}.version-row:hover{background:#fafafa}.version-chevron{font-size:20px;line-height:1}.version-title{display:grid;gap:3px;min-width:0;overflow-wrap:anywhere}.version-title small,.published-date{color:#686868;font-size:12px}.version-details-label{grid-column:2;font-size:12px;color:#555}.version-status{border-radius:999px;background:#eee;padding:4px 9px;font-size:11px;font-weight:700}.version-status[data-status=PUBLISHED]{background:var(--color-status-success-bg);color:var(--color-status-success-text)}.version-status[data-status=DRAFT]{background:var(--color-status-warning-bg);color:var(--color-status-warning-text)}.version-workflow{padding:14px;border-top:1px solid #eee}.published-date{margin:0 0 12px}
    .versions-toggle:focus-visible,.version-row:focus-visible{outline:2px solid var(--color-accent-indigo);outline-offset:-3px}.version-title small{line-height:1.5}.version-status{align-self:start}
    @media(max-width:600px){.card-heading{gap:9px;padding:13px}.scenario-meta{line-height:1.35}.status-pill{padding:4px 7px;font-size:11px}}
    .finalize-button{flex:none;border:1px solid #dedede;border-radius:999px;background:#fff;padding:7px 10px;font:inherit;font-size:12px;cursor:pointer}.finalize-button:focus-visible{outline:2px solid #171717;outline-offset:2px}
    @media(max-width:600px){.scenario-heading{flex-wrap:wrap;padding-bottom:8px}.scenario-heading>.card-heading{flex-basis:100%}.finalize-button{margin-left:13px}}
  `]
})
export class ScenarioWorkflowCardComponent implements OnChanges {
  deletionOptions?: DeletionOptions;
  @Output() archived = new EventEmitter<void>();
  @Output() removed = new EventEmitter<void>();
  @Input({ required: true }) item!: ScenarioWorkflowItem;
  @Input() expanded = false;
  @Input() selectedVersionId?: string;
  @Output() toggle = new EventEmitter<ScenarioWorkflowItem>();
  @Output() selectVersion = new EventEmitter<string>();
  @Output() versionRead = new EventEmitter<PersistedRobotScenarioVersion>();
  @Output() versionCreated = new EventEmitter<DraftFromPreviewReceipt>();
  @Output() finalize = new EventEmitter<string>();
  @Input() editableProject = true;
  @Input() editVersionId?: string;
  versionsOpen = true;
  private expandedVersions = new Set<string>();
  private visitedVersions = new Set<string>();
  private readonly workflow = inject(ScenarioWorkflowCenterService);
  private readonly security = inject(SecurityContextService);

  ngOnChanges(changes: SimpleChanges): void {
    this.security.ensure(this.item.scenario.projectId);
    if (changes['selectedVersionId'] && this.selectedVersionId
      && changes['selectedVersionId'].previousValue !== this.selectedVersionId) {
      this.expandedVersions = new Set(this.expandedVersions).add(this.selectedVersionId);
      this.visitedVersions = new Set(this.visitedVersions).add(this.selectedVersionId);
    }
  }

  get currentVersion() { return this.workflow.currentVersion(this.item); }
  get finalizableVersion() {
    if (!this.editableProject || this.item.scenario.status !== 'ACTIVE' || !this.security.can('SCENARIO_UPDATE',this.item.scenario.projectId)) return undefined;
    return this.orderedVersions.find(v => v.id === this.selectedVersionId && v.publicationStatus === 'DRAFT')
      ?? this.orderedVersions.find(v => v.publicationStatus === 'DRAFT');
  }
  get versionUnavailable(): boolean { return this.item.versions === null; }
  get orderedVersions() { return [...(this.item.versions ?? [])].sort((a, b) => b.versionNumber - a.versionNumber); }
  trackVersion(_index: number, version: PersistedRobotScenarioVersionSummary): string { return version.id; }
  isVersionExpanded(versionId: string): boolean { return this.expandedVersions.has(versionId); }
  hasVisitedVersion(versionId: string): boolean { return this.visitedVersions.has(versionId); }
  activeAction(version: PersistedRobotScenarioVersionSummary): ScenarioWorkflowAction | undefined {
    return version.id === this.editVersionId && version.publicationStatus === 'DRAFT' ? 'EDIT'
      : version.publicationStatus === 'PUBLISHED' ? 'EXECUTION' : undefined;
  }
  toggleVersion(version: PersistedRobotScenarioVersionSummary): void {
    if (this.isVersionExpanded(version.id)) { this.expandedVersions.delete(version.id); this.expandedVersions = new Set(this.expandedVersions); return; }
    this.expandedVersions = new Set(this.expandedVersions).add(version.id);
    this.visitedVersions = new Set(this.visitedVersions).add(version.id);
    this.selectVersion.emit(version.id);
  }
  get statusLabel(): string {
    if (this.item.scenario.status === 'ARCHIVED') return 'ARCHIVÉ';
    return this.currentVersion?.publicationStatus ??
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
}
