import { SchedulerLike, Subscription, asyncScheduler, timer } from 'rxjs';
import { TestProject } from '../../core/models/project.models';
import { CoherentRobotPlanPreviewReceipt } from '../../core/models/robot-scenario-workflow.models';
import { RobotPlanPreviewApiService, RobotPlanPreviewContractError } from '../../core/services/robot-plan-preview-api.service';
import { LocalWorkflowRequestOptions, RobotPlanPreviewDiagnosticError, RobotWorkflowHttpError } from '../../core/services/robot-workflow-http';

export interface WorkbenchProblem {
  kind: 'authorization' | 'catalog' | 'contract' | 'network' | 'other';
  title: string;
  message: string;
  status?: number;
  code?: string;
  catalogEligibilityStatus?: string | null;
}

export type WorkbenchState =
  | { kind: 'empty'; notice: string }
  | { kind: 'loading' }
  | { kind: 'assembled'; preview: CoherentRobotPlanPreviewReceipt }
  | { kind: 'refused'; refusal: RobotPlanPreviewDiagnosticError }
  | { kind: 'expired'; preview?: CoherentRobotPlanPreviewReceipt }
  | { kind: 'error'; problem: WorkbenchProblem };

export function workbenchProblem(error: unknown): WorkbenchProblem {
  if (error instanceof RobotPlanPreviewContractError) return {
    kind: 'contract', title: 'Réponse serveur incompatible',
    message: 'La compréhension et le plan ne peuvent pas être présentés ensemble. Le serveur a renvoyé un contrat ancien ou incohérent.'
  };
  if (!(error instanceof RobotWorkflowHttpError)) return {
    kind: 'other', title: 'Preview indisponible', message: 'Une erreur inattendue empêche de consulter la preview.'
  };
  const details = { status: error.status, code: error.code, catalogEligibilityStatus: error.catalogEligibilityStatus };
  if (error.status === 401 || error.status === 403) return { ...details, kind: 'authorization', title: 'Accès refusé',
    message: 'Vérifiez votre accès au projet et la configuration des autorisations côté serveur.' };
  if (error.code === 'PROJECT_ROBOT_CATALOG_UNAVAILABLE' || error.catalogEligibilityStatus) return {
    ...details, kind: 'catalog', title: 'Catalogue certifié V4 indisponible',
    message: 'Le backend refuse l’utilisation du catalogue ou de sa certification. Une correction de la configuration est nécessaire.'
  };
  if (error.status === 0) return { ...details, kind: 'network', title: 'Connexion impossible',
    message: 'La réponse du serveur n’a pas pu être reçue. Aucune nouvelle demande ne sera envoyée automatiquement.' };
  return { ...details, kind: 'other', title: 'Preview indisponible', message: error.message };
}

/** Ephemeral D2 session. It has no storage and can only request a coherent preview. */
export class ScenarioWorkbenchSession {
  project?: TestProject;
  text = '';
  state: WorkbenchState = { kind: 'empty', notice: '' };
  private revision = 0;
  private request?: Subscription;
  private expiration?: Subscription;
  private disposed = false;

  constructor(private readonly api: Pick<RobotPlanPreviewApiService, 'createCoherentPreview'>,
              private readonly clock: SchedulerLike = asyncScheduler,
              private readonly onResult?: () => void) {}

  get validText(): boolean { return this.text.trim().length >= 10 && this.text.length <= 4000; }
  get canGenerate(): boolean { return !this.disposed && !!this.project?.active && this.validText && this.state.kind !== 'loading'; }

  setProject(project: TestProject | undefined): void {
    const changed = this.project?.id !== project?.id || this.project?.configurationVersion !== project?.configurationVersion ||
      this.project?.active !== project?.active;
    this.project = project;
    if (changed) this.invalidate('Le projet a changé. Demandez une nouvelle preview pour ce contexte.');
  }

  setText(text: string): void {
    if (text === this.text) return;
    this.text = text;
    this.invalidate('La description a changé. Demandez une nouvelle preview pour ce contenu.');
  }

  private invalidate(notice: string): void {
    const hadAnalysis = this.state.kind !== 'empty';
    ++this.revision;
    this.request?.unsubscribe(); this.request = undefined;
    this.expiration?.unsubscribe(); this.expiration = undefined;
    this.state = { kind: 'empty', notice: hadAnalysis ? notice : '' };
  }

  generate(options?: LocalWorkflowRequestOptions): void {
    if (!this.canGenerate || !this.project) return;
    this.invalidate('');
    const revision = this.revision;
    this.state = { kind: 'loading' };
    // The revision check also protects against non-cancellable responses and callbacks already queued.
    const current = () => !this.disposed && revision === this.revision && this.state.kind === 'loading';
    try {
      this.request = this.api.createCoherentPreview(this.project.id, { businessRequest: this.text }, options).subscribe({
        next: preview => {
          if (!current()) return;
          this.state = { kind: 'assembled', preview };
          this.armExpiration(revision);
          this.onResult?.();
        },
        error: (error: unknown) => {
          if (!current()) return;
          this.state = error instanceof RobotPlanPreviewDiagnosticError ? { kind: 'refused', refusal: error }
            : error instanceof RobotWorkflowHttpError && error.status === 410 ? { kind: 'expired' }
            : { kind: 'error', problem: workbenchProblem(error) };
          if (this.state.kind === 'refused') this.onResult?.();
        },
        complete: () => {
          if (current()) this.state = { kind: 'error', problem: workbenchProblem(new RobotPlanPreviewContractError()) };
        }
      });
    } catch (error) {
      if (current()) this.state = { kind: 'error', problem: workbenchProblem(error) };
    }
  }

  refreshExpiration(): void {
    if (this.state.kind === 'assembled' && Date.parse(this.state.preview.expiresAt) <= this.clock.now()) {
      this.state = { kind: 'expired', preview: this.state.preview };
      this.expiration?.unsubscribe(); this.expiration = undefined;
    }
  }

  private armExpiration(revision: number): void {
    this.refreshExpiration();
    if (this.state.kind !== 'assembled') return;
    const remaining = Date.parse(this.state.preview.expiresAt) - this.clock.now();
    // Clamp long delays; recheck the absolute server deadline after sleep or a clock adjustment.
    this.expiration = timer(Math.min(remaining, 60_000), this.clock).subscribe(() => {
      if (!this.disposed && revision === this.revision) this.armExpiration(revision);
    });
  }

  dispose(): void {
    this.disposed = true;
    this.invalidate('');
    this.text = ''; this.project = undefined;
  }
}
