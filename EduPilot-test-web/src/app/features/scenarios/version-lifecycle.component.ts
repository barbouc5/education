import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, Output } from '@angular/core';
import { PersistedRobotScenarioVersion } from '../../core/models/persisted-robot-scenario.models';
import { PublicationOperation, ScenarioPreparationAudits } from '../../core/models/robot-scenario-workflow.models';
import { ScenarioVersionProvenance, isScenarioVersionProvenance } from '../../core/models/scenario-provenance.models';
import { isPreparationAudits, isPublicationOperation, publicationConsistent } from '../scenario-library/scenario-publication.contract';

export type LifecycleStepId = 'design' | 'validation' | 'preparation' | 'publication';
/** Presentation of persisted evidence only; never an authorization for a mutation. */
@Component({
  selector: 'app-version-lifecycle', standalone: true, imports: [CommonModule],
  template: `
    <section class="lifecycle" [attr.aria-label]="'Cycle de vie de la version V' + version.versionNumber">
      <button type="button" class="lifecycle-toggle" [attr.aria-expanded]="open"
        [attr.aria-controls]="'lifecycle-' + version.id" (click)="open = !open">
        <span aria-hidden="true">{{ open ? '⌄' : '›' }}</span><strong>Cycle de vie · V{{ version.versionNumber }}</strong>
      </button>
      <div [hidden]="!open" [id]="'lifecycle-' + version.id">
        <div class="lifecycle-toolbar"><span>Parcours de publication</span><button type="button" class="secondary-button refresh-lifecycle" [disabled]="loading" (click)="refreshRequested.emit()">Relire les preuves</button></div>
        <p *ngIf="loading" role="status">Lecture des preuves persistées de cette version…</p>
        <p *ngIf="error" role="status">Preuves indisponibles : {{ error }}</p>
        <ol class="steps">
          <li *ngFor="let step of steps; let i = index; trackBy: trackStep" [attr.data-state]="step.state" [attr.data-step]="step.id">
            <button type="button" class="step-action" [class.selected]="selectedStep === step.id"
              [attr.aria-label]="step.label + ' — ' + stateLabel(step.state) + '. Consulter les preuves de V' + version.versionNumber"
              [attr.aria-describedby]="'step-proof-' + version.id + '-' + step.id"
              [attr.aria-controls]="'version-section-' + version.id + '-' + step.section"
              (click)="selectStep(step.id)">
              <span class="step-marker" aria-hidden="true">{{ step.state === 'COMPLETED' ? '✓' : i + 1 }}</span>
              <span class="step-copy"><strong>{{ step.shortLabel }}</strong><span class="step-state" [attr.data-tone]="stateTone(step.state)">{{ stateLabel(step.state) }}</span></span>
              <span class="step-link" aria-hidden="true">↗</span>
            </button>
            <span class="proof-description" [id]="'step-proof-' + version.id + '-' + step.id">{{ step.detail }}</span>
          </li>
        </ol>
        <p class="lifecycle-note">Sélectionnez une étape pour consulter ses preuves. La publication et le résultat Robot sont indépendants.</p>
      </div>
    </section>`,
  styles: [`
    :host{display:block}.lifecycle{border:1px solid var(--color-border-separator);border-radius:var(--border-radius-lg);overflow:hidden;margin-bottom:18px;background:var(--color-surface)}
    .lifecycle-toggle{display:flex;align-items:center;gap:10px;width:100%;border:0;padding:14px 16px;text-align:left;background:var(--color-bg-app);color:var(--color-text-primary);font:inherit;cursor:pointer}.lifecycle>div{padding:16px}.lifecycle [hidden]{display:none!important}
    .lifecycle-toolbar{display:flex;align-items:center;justify-content:space-between;gap:12px;margin-bottom:14px;color:var(--color-text-secondary);font-size:12px}.refresh-lifecycle{min-height:32px;font-size:12px}
    .steps{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:10px;list-style:none;margin:0;padding:0}.steps li{position:relative;min-width:0}.steps li+li::before{position:absolute;left:-10px;top:50%;width:10px;text-align:center;content:'›';color:var(--color-text-secondary)}
    .step-action{display:flex;align-items:center;gap:8px;min-height:82px;width:100%;padding:12px 10px;border:1px solid var(--color-border-separator);border-radius:12px;background:var(--color-surface);color:var(--color-text-primary);text-align:left;font:inherit;cursor:pointer}.step-action:hover,.step-action.selected{border-color:var(--color-accent-indigo);background:#eef2ff}.step-copy{display:grid;gap:7px;min-width:0}.step-copy strong{font-size:13px;line-height:1.35}.step-marker{display:grid;place-items:center;flex:none;width:23px;height:23px;border:1px solid var(--color-border-separator);border-radius:50%;font-size:12px;font-weight:700}.step-link{margin-left:auto;font-size:12px;color:var(--color-text-secondary)}
    li[data-state=COMPLETED] .step-marker{border-color:var(--color-status-success-text);background:var(--color-status-success-bg);color:var(--color-status-success-text)}.step-state{justify-self:start;border-radius:999px;padding:3px 7px;background:var(--color-bg-app);color:var(--color-text-secondary);font-size:11px;font-weight:650}.step-state[data-tone=success]{background:var(--color-status-success-bg);color:var(--color-status-success-text)}.step-state[data-tone=pending]{background:var(--color-status-warning-bg);color:var(--color-status-warning-text)}.step-state[data-tone=unavailable]{background:var(--color-status-danger-bg);color:var(--color-status-danger-text)}
    .lifecycle-note,p[role=status]{margin:12px 0 0;color:var(--color-text-secondary);font-size:12px;line-height:1.5}.proof-description{position:absolute;width:1px;height:1px;padding:0;margin:-1px;overflow:hidden;clip-path:inset(50%);white-space:nowrap}button:focus-visible{outline:2px solid var(--color-accent-indigo);outline-offset:2px}
    @media(max-width:850px){.steps{grid-template-columns:repeat(2,minmax(0,1fr))}.steps li::before{display:none}.step-action{min-height:76px}}@media(max-width:440px){.steps{grid-template-columns:1fr}.step-action{min-height:62px}.lifecycle-toolbar{align-items:start;flex-direction:column}.lifecycle>div{padding:12px}}
  `]
})
export class VersionLifecycleComponent {
  @Input({ required: true }) version!: PersistedRobotScenarioVersion;
  @Input({ required: true }) provenance!: ScenarioVersionProvenance;
  @Input() audits?: ScenarioPreparationAudits;
  @Input() operation?: PublicationOperation | null;
  @Input() loading = false;
  @Input() error = '';
  @Output() refreshRequested = new EventEmitter<void>();
  @Output() sectionRequested = new EventEmitter<LifecycleStepId>();
  open = true;
  selectedStep?: LifecycleStepId;

  trackStep(_index: number, step: { id: string }): string { return step.id; }
  selectStep(id: LifecycleStepId): void { this.selectedStep = id; this.sectionRequested.emit(id); }
  stateLabel(state: string): string {
    if (state === 'COMPLETED') return 'Confirmé';
    if (state === 'NOT_APPLICABLE') return 'Historique';
    if (state === 'UNKNOWN') return this.loading ? 'Lecture…' : this.error ? 'Indisponible' : 'Inconnu';
    return state === 'IN_PROGRESS' ? 'En cours' : 'En attente';
  }
  stateTone(state: string): string {
    return state === 'COMPLETED' ? 'success' : state === 'UNKNOWN' && this.error ? 'unavailable'
      : state === 'IN_PROGRESS' || state === 'NOT_STARTED' ? 'pending' : 'unknown';
  }

  get steps() {
    const v = this.version, scope = { projectId: v.projectId, scenarioId: v.scenarioId, versionId: v.id };
    const origin = isScenarioVersionProvenance(this.provenance, v.projectId, v.scenarioId, v.id) ? this.provenance : undefined;
    const audits = !this.loading && isPreparationAudits(this.audits, scope) ? this.audits : undefined;
    const preparation = audits?.sourcePreparation;
    const prepared = preparation && preparation.sourceSha256 === v.robotSourceSha256 && typeof v.robotSource === 'string';
    const op = !this.loading && isPublicationOperation(this.operation, scope) ? this.operation : undefined;
    const consistent = audits && op && publicationConsistent(v, audits, op);
    const published = consistent && op.state === 'PUBLISHED';
    return [
      { id: 'design' as const, shortLabel: 'Conception D6', label: 'Conception déterministe et provenance D6', section: 'metadata' as const,
        state: origin?.kind === 'DETERMINISTIC' ? 'COMPLETED' : origin?.kind === 'HISTORICAL' ? 'NOT_APPLICABLE' : 'UNKNOWN',
        detail: origin?.kind === 'DETERMINISTIC' ? `Provenance D6 persistée · catalogue V${origin.robotPlanAssembly.catalogConfigurationVersion}.`
          : origin?.kind === 'HISTORICAL' && v.publicationStatus === 'DRAFT'
            ? 'Ancien DRAFT sans preuve D6. Reprenez-le avec « Finaliser », enregistrez les étapes puis générez le script Robot sans IA pour établir une provenance certifiée avant validation et publication.'
            : origin?.kind === 'HISTORICAL' ? 'Version historique sans provenance déterministe déclarée.' : 'Provenance inconnue ou indisponible.' },
      { id: 'validation' as const, shortLabel: 'Validation métier', label: 'Validation métier', section: 'audits' as const,
        state: audits ? audits.businessValidations.length ? 'COMPLETED' : 'NOT_STARTED' : 'UNKNOWN',
        detail: audits ? audits.businessValidations.length ? `${audits.businessValidations.length} audit(s) de validation enregistré(s) pour cette version.`
          : 'Aucun audit de validation métier enregistré pour cette version.' : 'Validation métier inconnue ou indisponible.' },
      { id: 'preparation' as const, shortLabel: 'Préparation Robot', label: 'Préparation de source Robot', section: 'audits' as const,
        state: prepared ? 'COMPLETED' : audits && !preparation ? 'NOT_STARTED' : 'UNKNOWN',
        detail: prepared ? `Préparation persistée · SHA-256 ${preparation.sourceSha256} · ${preparation.sourceBytes} octets.`
          : audits && !preparation ? 'Aucune préparation enregistrée pour cette version.' : 'Préparation inconnue, indisponible ou incohérente.' },
      { id: 'publication' as const, shortLabel: 'Publication V11', label: 'Publication durable V11', section: 'publication' as const,
        state: published ? 'COMPLETED' : consistent && op.state !== 'PUBLISHED' ? 'IN_PROGRESS'
          : this.operation === null && v.publicationStatus === 'DRAFT' && !this.loading && !this.error ? 'NOT_STARTED' : 'UNKNOWN',
        detail: published ? `Publication V11 confirmée · ${op.reservation.fileName}.`
          : op ? `${consistent ? 'Opération V11' : 'Lectures V11 incohérentes'} : ${op.state} · statut version : ${v.publicationStatus}.`
          : `Statut version : ${v.publicationStatus} · preuve de publication V11 ${this.operation === null ? 'absente' : 'indisponible'}.` }
    ];
  }
}
