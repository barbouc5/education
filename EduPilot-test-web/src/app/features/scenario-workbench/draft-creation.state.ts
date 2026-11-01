import { Subscription } from 'rxjs';
import { CoherentRobotPlanPreviewReceipt, CreateDraftFromPreviewRequest, DraftFromPreviewReceipt } from '../../core/models/robot-scenario-workflow.models';
import { RobotPlanPreviewApiService } from '../../core/services/robot-plan-preview-api.service';
import { LocalWorkflowRequestOptions, RobotWorkflowHttpError } from '../../core/services/robot-workflow-http';

export type DraftCreationState = { kind: 'editing' } | { kind: 'pending' } | { kind: 'success'; receipt: DraftFromPreviewReceipt }
  | { kind: 'error' | 'ambiguous'; message: string; code?: string; status?: number };

export class DraftCreationSession {
  name = '';
  description = '';
  locallyExpired = false;
  state: DraftCreationState = { kind: 'editing' };
  private command?: Readonly<CreateDraftFromPreviewRequest>;
  private request?: Subscription;
  private disposed = false;
  private wasAmbiguous = false;
  constructor(private readonly api: Pick<RobotPlanPreviewApiService, 'createDraft'>,
              readonly projectId: string, readonly preview: CoherentRobotPlanPreviewReceipt,
              private readonly now = () => Date.now(),
              private readonly onCreated: (receipt: DraftFromPreviewReceipt) => void = () => {}) {}
  get frozen(): boolean { return !!this.command; }
  get eligible(): boolean { return !this.disposed && !this.locallyExpired && this.preview.robotPlanAssembly.projectId === this.projectId && Date.parse(this.preview.expiresAt) > this.now(); }
  get validMetadata(): boolean { return !!this.name.trim() && this.name.length <= 160 && !!this.description.trim() && this.description.length <= 4000; }
  get canCreate(): boolean { return this.state.kind === 'editing' && this.eligible && this.validMetadata; }
  get canRepeat(): boolean {
    return !this.disposed && !!this.command && (this.state.kind === 'ambiguous' || this.state.kind === 'error') &&
      this.state.code !== 'PREVIEW_ALREADY_CONSUMED' && this.state.code !== 'PREVIEW_EXPIRED' && (this.wasAmbiguous || this.eligible);
  }
  submit(options?: LocalWorkflowRequestOptions): void {
    if (!this.canCreate && !this.canRepeat) return;
    if (!this.command) this.command = Object.freeze({ previewId: this.preview.previewId, businessName: this.name.trim(), businessDescription: this.description.trim() });
    this.state = { kind: 'pending' };
    const fail = (error: unknown) => {
      if (this.disposed || this.state.kind !== 'pending') return;
      const e = error instanceof RobotWorkflowHttpError ? error : undefined;
      if (!e || e.status === 0 || e.status >= 500) this.wasAmbiguous = true;
      const message = e?.code === 'PREVIEW_ALREADY_CONSUMED' ? 'Cette preview a été consommée par une demande différente. Consultez la bibliothèque.'
        : e?.code === 'PREVIEW_EXPIRED' ? 'Le serveur refuse cette preview expirée. Aucun reçu de création n’a été obtenu.'
        : e?.status === 401 || e?.status === 403 ? 'Accès refusé au projet ou à la preview. Vérifiez les autorisations de cet environnement.'
        : this.wasAmbiguous ? 'Résultat inconnu : le serveur peut avoir créé le brouillon. Aucun succès n’est confirmé sans reçu.'
        : e?.message ?? 'La création du brouillon a été refusée.';
      this.state = { kind: this.wasAmbiguous ? 'ambiguous' : 'error', message, code: e?.code, status: e?.status };
    };
    try {
      this.request = this.api.createDraft(this.projectId, this.command, options).subscribe({
        next: receipt => {
          if (this.disposed || this.state.kind !== 'pending') return;
          if (!validReceipt(receipt)) { fail(new Error('Missing receipt')); return; }
          this.state = { kind: 'success', receipt };
          this.onCreated(receipt);
        }, error: fail, complete: () => { if (this.state.kind === 'pending') fail(new Error('Missing receipt')); }
      });
    } catch (error) { fail(error); }
  }
  dispose(): void { this.disposed = true; this.request?.unsubscribe(); this.command = undefined; this.name = ''; this.description = ''; this.state = { kind: 'editing' }; }
}
function validReceipt(value: unknown): value is DraftFromPreviewReceipt {
  if (!value || typeof value !== 'object') return false;
  const r = value as Record<string, unknown>;
  return typeof r.scenarioId === 'string' && !!r.scenarioId && typeof r.versionId === 'string' && !!r.versionId &&
    Number.isInteger(r.versionNumber) && (r.versionNumber as number) > 0 && (r.publicationStatus === 'DRAFT' || r.publicationStatus === 'PUBLISHED');
}
