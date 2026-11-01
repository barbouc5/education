import { Subscription } from 'rxjs';
import { PersistedRobotScenario, PersistedRobotScenarioVersion } from '../../core/models/persisted-robot-scenario.models';
import { BusinessValidationReceipt, BusinessValidationRequest, ScenarioBusinessReview, SourcePreparationReceipt, SourcePreparationRequest } from '../../core/models/robot-scenario-workflow.models';
import { RobotScenarioWorkflowApiService } from '../../core/services/robot-scenario-workflow-api.service';
import { LocalWorkflowRequestOptions, RobotWorkflowHttpError } from '../../core/services/robot-workflow-http';
import { validPreparation, validReview, validValidation } from './business-review.contract';
import { ScenarioVersionMutationGate } from './scenario-version-mutation-gate';
import { isPreparationAudits } from './scenario-publication.contract';

export type ReviewOperation = 'idle' | 'pending' | 'confirmed' | 'ambiguous' | 'refused';
/** Receipts come only from server mutations or verified audit reads, never browser storage or source presence. */
export class BusinessReviewSession {
  review?: ScenarioBusinessReview;
  confirmed = false;
  loading = false;
  validationLoading = false;
  validationLookupDone = false;
  validationReused = false;
  validationMessage = '';
  validation?: BusinessValidationReceipt;
  preparation?: SourcePreparationReceipt;
  sourceVersion?: PersistedRobotScenarioVersion;
  validationState: ReviewOperation = 'idle';
  preparationState: ReviewOperation = 'idle';
  message = '';
  sourceMessage = '';
  sourceLoading = false;
  private validationCommand?: Readonly<BusinessValidationRequest>;
  private preparationCommand?: Readonly<SourcePreparationRequest>;
  private revision = 0;
  private requests = new Subscription();
  private disposed = false;
  constructor(private readonly api: RobotScenarioWorkflowApiService, readonly scenario: PersistedRobotScenario,
              readonly version: PersistedRobotScenarioVersion, private readonly newKey = () => crypto.randomUUID(),
              private readonly gate = new ScenarioVersionMutationGate()) {}
  get busy(): boolean { return this.gate.busy || this.loading || this.validationLoading || this.validationState === 'pending' || this.preparationState === 'pending' || this.sourceLoading; }
  get canValidate(): boolean { return !!this.review && this.validationLookupDone && !this.busy && !this.disposed && this.confirmed && this.validationState === 'idle'; }
  get canPrepare(): boolean { return !!this.review && !!this.validation && !this.busy && !this.disposed && this.preparationState === 'idle'; }
  load(): void {
    if (this.busy || this.disposed) return;
    this.clear(); this.loading = true;
    const revision = this.revision;
    this.requests.add(this.api.getBusinessReview(this.version.projectId, this.scenario.id, this.version.id).subscribe({
      next: value => {
        if (!this.current(revision)) return;
        if (!validReview(value, this.scenario, this.version)) { this.message = 'Contenu incomplet ou différent de la version affichée. Rechargez la page avant toute confirmation.'; return; }
        this.review = freeze(structuredClone(value));
      }, error: error => { if (this.current(revision)) { this.loading = false; this.message = describe(error); } },
      complete: () => {
        if (!this.current(revision)) return;
        this.loading = false;
        if (this.review) this.loadPersistedValidation(revision);
        else if (!this.message) this.message = 'Aucun contenu reçu. Aucune validation possible.';
      }
    }));
  }
  /** Part of the explicit content read. No approval or preparation is created by this GET. */
  private loadPersistedValidation(revision: number): void {
    const review = this.review!;
    this.validationLoading = true;
    this.requests.add(this.api.getPreparationAudits(review.projectId, review.scenarioId, review.versionId).subscribe({
      next: audits => {
        if (!this.current(revision)) return;
        if (!isPreparationAudits(audits, review)) {
          this.validationMessage = 'Audits absents ou incohérents. Relisez le contenu avant toute validation ou préparation.';
          return;
        }
        const matching = audits.businessValidations.filter(v => validValidation(v, review, v.idempotencyKey));
        // Preserve the existing preparation command when several approvals cover the same content.
        const receipt = audits.sourcePreparation?.contentHash === review.contentHash
          ? matching.find(v => v.id === audits.sourcePreparation!.validationId)
          : matching.at(-1); // The server sorts audits by validation time, then identifier.
        if (receipt) {
          this.validation = freeze(structuredClone(receipt));
          this.validationState = 'confirmed';
          this.validationReused = true;
        } else {
          this.validationMessage = 'Aucune validation métier enregistrée ne correspond au contenu courant. Une confirmation explicite est nécessaire.';
        }
        this.validationLookupDone = true;
      },
      error: error => {
        if (!this.current(revision)) return;
        this.validationLoading = false;
        this.validationMessage = `Validations enregistrées non vérifiées. Relisez le contenu avant toute nouvelle approbation. ${describe(error)}`;
      },
      complete: () => {
        if (!this.current(revision)) return;
        this.validationLoading = false;
        if (!this.validationLookupDone && !this.validationMessage)
          this.validationMessage = 'Aucun audit reçu. Relisez le contenu avant toute validation ou préparation.';
      }
    }));
  }
  validate(options?: LocalWorkflowRequestOptions): void {
    if (!this.canValidate || !this.review) return;
    // No fallback key based on time or Math.random. Failure requires another explicit attempt.
    try { this.validationCommand = Object.freeze({ expectedContentHash: this.review.contentHash, idempotencyKey: this.newKey() }); }
    catch { this.message = 'Impossible de générer une clé d’idempotence. Aucune demande envoyée.'; return; }
    this.sendValidation(options);
  }
  repeatValidation(options?: LocalWorkflowRequestOptions): void {
    if (!this.busy && this.validationState === 'ambiguous' && this.validationCommand && this.review && !this.disposed) this.sendValidation(options);
  }
  private sendValidation(options?: LocalWorkflowRequestOptions): void {
    if (!this.gate.acquire(this)) return;
    const command = this.validationCommand!, review = this.review!, revision = this.revision;
    this.validationState = 'pending'; this.message = '';
    this.requests.add(this.api.validateBusiness(review.projectId, review.scenarioId, review.versionId, command, options).subscribe({
      next: receipt => {
        if (!this.current(revision)) return;
        if (!validValidation(receipt, review, command.idempotencyKey)) { this.fail('validation', undefined); return; }
        this.validation = freeze(structuredClone(receipt)); this.validationState = 'confirmed'; this.validationMessage = ''; this.gate.release(this);
      }, error: error => { if (this.current(revision)) this.fail('validation', error); },
      complete: () => { if (this.current(revision) && this.validationState === 'pending') this.fail('validation', undefined); }
    }));
  }
  prepare(options?: LocalWorkflowRequestOptions): void {
    if (!this.canPrepare || !this.review || !this.validation) return;
    this.preparationCommand = Object.freeze({ validationId: this.validation.id, expectedContentHash: this.review.contentHash });
    this.sendPreparation(options);
  }
  repeatPreparation(options?: LocalWorkflowRequestOptions): void {
    if (!this.busy && this.preparationState === 'ambiguous' && this.preparationCommand && this.review && !this.disposed) this.sendPreparation(options);
  }
  private sendPreparation(options?: LocalWorkflowRequestOptions): void {
    if (!this.gate.acquire(this)) return;
    const command = this.preparationCommand!, review = this.review!, revision = this.revision;
    this.preparationState = 'pending'; this.message = '';
    this.requests.add(this.api.prepareSource(review.projectId, review.scenarioId, review.versionId, command, options).subscribe({
      next: receipt => {
        if (!this.current(revision)) return;
        if (!validPreparation(receipt, review, command.validationId)) { this.fail('preparation', undefined); return; }
        this.preparation = freeze(structuredClone(receipt)); this.preparationState = 'confirmed'; this.gate.release(this);
      }, error: error => { if (this.current(revision)) this.fail('preparation', error); },
      complete: () => { if (this.current(revision) && this.preparationState === 'pending') this.fail('preparation', undefined); }
    }));
  }
  /** Source is read separately; a lost GET never causes a second preparation POST. */
  readSource(): void {
    if (this.busy || !this.preparation || this.disposed) return;
    const receipt = this.preparation, revision = this.revision;
    this.sourceVersion = undefined; this.sourceMessage = ''; this.sourceLoading = true;
    this.requests.add(this.api.getVersion(this.version.projectId, this.scenario.id, this.version.id).subscribe({
      next: v => {
        if (!this.current(revision)) return;
        if (v.projectId !== receipt.projectId || v.scenarioId !== receipt.scenarioId || v.id !== receipt.versionId ||
            v.robotSourceSha256 !== receipt.sourceSha256 || typeof v.robotSource !== 'string' || v.publicationStatus !== 'DRAFT') {
          this.sourceMessage = 'Source absente ou lecture différente du reçu. Rechargez la version ; aucun nouvel état n’est déduit.'; return;
        }
        this.sourceVersion = v;
      }, error: error => { if (this.current(revision)) { this.sourceLoading = false; this.sourceMessage = describe(error); } },
      complete: () => { if (this.current(revision)) { this.sourceLoading = false; if (!this.sourceVersion && !this.sourceMessage) this.sourceMessage = 'Aucune source reçue.'; } }
    }));
  }
  private fail(operation: 'validation' | 'preparation', error: unknown): void {
    this.gate.release(this);
    const e = error instanceof RobotWorkflowHttpError ? error : undefined;
    const ambiguous = !e || e.status === 0 || e.status >= 500;
    if (operation === 'validation') this.validationState = ambiguous ? 'ambiguous' : 'refused';
    else this.preparationState = ambiguous ? 'ambiguous' : 'refused';
    this.message = ambiguous ? 'Résultat inconnu : l’opération peut avoir abouti. Aucun succès confirmé. Vous pouvez renvoyer manuellement la même demande.' : describe(error);
    // Any explicit server refusal requires a fresh read and confirmation, including hash/V4 conflicts.
    if (!ambiguous) { this.confirmed = false; this.validation = undefined; this.preparation = undefined; this.sourceVersion = undefined; }
  }
  private current(revision: number): boolean { return !this.disposed && this.revision === revision; }
  private clear(): void {
    this.gate.release(this);
    this.revision++; this.requests.unsubscribe(); this.requests = new Subscription();
    this.review = undefined; this.confirmed = false; this.validation = undefined; this.preparation = undefined; this.sourceVersion = undefined;
    this.validationLoading = false; this.validationLookupDone = false; this.validationReused = false; this.validationMessage = '';
    this.validationCommand = undefined; this.preparationCommand = undefined; this.validationState = 'idle'; this.preparationState = 'idle';
    this.message = ''; this.sourceMessage = ''; this.sourceLoading = false;
  }
  dispose(): void { this.clear(); this.disposed = true; }
}
function freeze<T>(value: T): T {
  if (value && typeof value === 'object') { Object.values(value).forEach(freeze); Object.freeze(value); } return value;
}
function describe(error: unknown): string {
  if (!(error instanceof RobotWorkflowHttpError)) return 'Lecture indisponible. Aucun état métier n’est déduit.';
  const reason = error.status === 401 || error.status === 403 ? 'Permission ou authentification refusée.'
    : ['SCENARIO_REVIEW_STALE','BUSINESS_VALIDATION_STALE'].includes(error.code) ? 'Le contenu a changé. Relisez-le et confirmez-le à nouveau.'
    : error.code.includes('IDEMPOTENCY_CONFLICT') ? 'Une opération différente existe déjà. Aucun succès n’est déduit de ce conflit.'
    : error.catalogEligibilityStatus?.startsWith('CATALOG_VALIDATION_') || error.catalogEligibilityStatus === 'CATALOG_DESIGN_DISABLED' ? 'Le catalogue logique doit être validé ou réactivé pour la conception.'
    : error.code === 'PROJECT_ROBOT_CATALOG_UNAVAILABLE' || error.code.includes('CERTIFICATION') ? 'Le catalogue requis pour cette opération est indisponible.'
    : 'Opération refusée ou contenu indisponible. Une nouvelle lecture est nécessaire.';
  return `${reason} ${error.code} (HTTP ${error.status})${error.catalogEligibilityStatus ? ' — ' + error.catalogEligibilityStatus : ''} : ${error.message}`;
}
