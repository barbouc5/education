import { SecurityActionDirective } from '../../shared/ui/security-action.directive';
import { FrenchDatePipe } from '../../shared/ui/french-date.pipe';
import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, OnChanges, OnDestroy, Output, SimpleChanges, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Subscription } from 'rxjs';
import { DraftFromPreviewReceipt } from '../../core/models/robot-scenario-workflow.models';
import {
  DeterministicCapability, DeterministicCapabilityParameter, DeterministicPreviewReceipt,
  DeterministicScenarioStepInput
} from '../../core/models/deterministic-scenario.models';
import { TestProject } from '../../core/models/project.models';
import { DeterministicScenarioApiService } from '../../core/services/deterministic-scenario-api.service';
import { RobotWorkflowHttpError } from '../../core/services/robot-workflow-http';
import { TestProjectService } from '../../core/services/test-project.service';

interface FormStep { capability: string; parameters: Record<string, string>; }
type RequestState = 'idle' | 'loading' | 'ready' | 'error';

@Component({
  selector: 'app-deterministic-scenario-form', standalone: true, imports: [SecurityActionDirective, CommonModule, FrenchDatePipe, FormsModule],
  template: `
    <section class="deterministic-form" aria-labelledby="deterministic-form-title">
      <h3 id="deterministic-form-title">Construire un scénario sans IA</h3>
      <p class="intro">Choisissez des actions métier disponibles dans le catalogue de ce projet. Aucun service IA n’est utilisé.</p>
      @if (!project?.active) {
        <p class="notice" role="status">Sélectionnez un projet actif pour charger ses capacités.</p>
      } @else {
        @if (capabilityState === 'loading') { <p role="status">Chargement des actions autorisées pour {{ project?.name }}…</p> }
        @if (capabilityState === 'error') { <div class="error-box" role="alert"><strong>{{ capabilityError }}</strong><p>{{ capabilityErrorCode }}</p></div> }
        @if (capabilityState === 'ready' && capabilities.length === 0) {
          <p class="notice" role="status">Aucune action déterministe compatible n’est disponible pour le catalogue de ce projet.</p>
        }
        @if (capabilityState === 'ready' && capabilities.length > 0) {
          <p class="notice">Conception disponible. La certification physique V4 sera contrôlée avant la préparation technique, la publication et l’exécution.</p>
          <form (ngSubmit)="requestPreview()" [attr.aria-busy]="previewState === 'loading'">
            <div class="metadata-grid">
              <label>Nom du scénario <span aria-hidden="true">*</span>
                <input name="scenario-name" required maxlength="120" [disabled]="definitionFrozen"
                  [(ngModel)]="name" (ngModelChange)="onDefinitionChanged()" aria-describedby="name-help">
                <small id="name-help">120 caractères maximum.</small>
              </label>
              <label>Description métier <span class="optional">(facultative)</span>
                <textarea name="scenario-description" rows="2" maxlength="4000" [disabled]="definitionFrozen"
                  [(ngModel)]="description" (ngModelChange)="onDefinitionChanged()"></textarea>
              </label>
            </div>

            <div class="steps-heading"><div><h4>Étapes métier</h4><p>De 1 à 25 étapes, dans l’ordre d’exécution.</p></div>
              <button type="button" class="secondary-button" (click)="addStep()" [disabled]="definitionFrozen || steps.length >= 25">＋ Ajouter une étape</button>
            </div>
            @for (step of steps; track $index; let i = $index) {
              <fieldset class="step-card" [disabled]="definitionFrozen">
                <legend>Étape {{ i + 1 }}</legend>
                <label [for]="'capability-' + i">Action métier</label>
                <select [id]="'capability-' + i" [name]="'capability-' + i" required
                  [ngModel]="step.capability" (ngModelChange)="setCapability(i, $event)">
                  <option value="">Choisir une action</option>
                  @for (capability of capabilities; track capability.id) {
                    <option [value]="capability.id">{{ capability.label }} — {{ capability.description }}</option>
                  }
                </select>
                @if (capabilityFor(step); as capability) {
                  @for (parameter of capability.parameters; track parameter.id) {
                    <label class="parameter-field" [for]="'parameter-' + i + '-' + parameter.id">
                      {{ parameter.label }} @if (parameter.required) { <span aria-hidden="true">*</span> }
                      @if (parameter.allowedValues.length > 0) {
                        <select [id]="'parameter-' + i + '-' + parameter.id" [name]="'parameter-' + i + '-' + parameter.id"
                          [required]="parameter.required" [ngModel]="parameterValue(step, parameter.id)"
                          (ngModelChange)="setParameter(i, parameter, $event)">
                          <option value="">Choisir une valeur autorisée</option>
                          @for (value of parameter.allowedValues; track value) { <option [value]="value">{{ value }}</option> }
                        </select>
                      } @else {
                        <input [id]="'parameter-' + i + '-' + parameter.id" [name]="'parameter-' + i + '-' + parameter.id"
                          [required]="parameter.required" [attr.maxlength]="parameter.maxLength || null"
                          [ngModel]="parameterValue(step, parameter.id)" (ngModelChange)="setParameter(i, parameter, $event)">
                      }
                      @if (parameter.maxLength > 0) { <small>{{ parameter.maxLength }} caractères maximum.</small> }
                    </label>
                  }
                  @if (!capability.parameters.length) { <p class="notice">Cette action ne demande aucun paramètre.</p> }
                }
                <div class="step-actions">
                  <button type="button" class="icon-button" (click)="moveStep(i, -1)" [disabled]="definitionFrozen || i === 0" [attr.aria-label]="'Déplacer l’étape ' + (i + 1) + ' vers le haut'">↑</button>
                  <button type="button" class="icon-button" (click)="moveStep(i, 1)" [disabled]="definitionFrozen || i === steps.length - 1" [attr.aria-label]="'Déplacer l’étape ' + (i + 1) + ' vers le bas'">↓</button>
                  <button type="button" class="remove-button" (click)="removeStep(i)" [disabled]="definitionFrozen">Supprimer</button>
                </div>
              </fieldset>
            }

            @if (formErrors.length) {
              <ul class="validation-errors" aria-label="Erreurs du formulaire">
                @for (message of formErrors; track message) { <li>{{ message }}</li> }
              </ul>
            }
            <div class="preview-actions">
              <button type="submit" class="primary-button" [disabled]="!canRequestPreview" eduPilotAction="SCENARIO_CREATE" [securityProject]="project?.id">
                {{ previewState === 'loading' ? 'Génération en cours…' : 'Générer la Preview déterministe' }}
              </button>
              @if (previewState === 'loading') { <span role="status">La réponse sera ignorée si le projet ou les étapes changent.</span> }
            </div>
            @if (previewError) { <div class="error-box" role="alert"><strong>{{ previewError }}</strong>@if (previewErrorCode) { <p>{{ previewErrorCode }}</p> }</div> }
          </form>
        }

        @if (preview; as result) {
          <section class="preview-result" aria-labelledby="deterministic-preview-title">
            <header><div><h4 id="deterministic-preview-title">Preview déterministe</h4>
              <p>Validation : <strong>{{ result.validation.status }}</strong> · Assemblage : <strong>{{ result.assembly.status }}</strong></p>
              <p>Expiration serveur : {{ result.expiresAt | frenchDate }}</p></div>
              <span class="status-badge">{{ result.generationMode }}</span></header>
            <h5>Étapes métier assemblées</h5>
            <ol class="preview-steps">
              @for (step of submittedSteps; track $index) {
                <li><strong>{{ capabilityLabel(step.capability) }}</strong>
                  @for (param of step.parameters | keyvalue; track param.key) { <span>{{ parameterLabel(step.capability, param.key) }} : {{ param.value }}</span> }
                </li>
              }
            </ol>
            @if (result.diagnostics.length || result.validation.diagnostics.length) {
              <div class="diagnostics" role="status"><h5>Diagnostics serveur</h5>
                <ul>@for (diagnostic of result.validation.diagnostics; track $index) { <li>{{ diagnostic }}</li> }
                  @for (diagnostic of result.diagnostics; track $index) { <li><strong>{{ diagnostic.code }}</strong> : {{ diagnostic.message }}</li> }</ul>
              </div>
            }
            <details class="plan-details"><summary>Plan technique assemblé (lecture seule)</summary>
              <ol>@for (robotStep of result.assembly.plan.steps; track $index) {
                <li><code>{{ robotStep.keyword }}</code>@if (robotStep.arguments.length) { <span> — {{ robotStep.arguments.join(' · ') }}</span> }</li>
              }</ol>
            </details>
            @if (draftError) { <div class="error-box" role="alert"><strong>{{ draftError }}</strong>@if (draftErrorCode) { <p>{{ draftErrorCode }}</p> }</div> }
            @if (draftReceipt) {
              <p class="success-box" role="status">DRAFT créé : version V{{ draftReceipt.versionNumber }} · {{ draftReceipt.publicationStatus }}. La publication et l’exécution restent des actions séparées.</p>
            } @else {
              <div class="draft-confirmation">
                <label><input type="checkbox" [disabled]="draftPending || definitionFrozen" [(ngModel)]="draftConfirmed" name="confirm-draft">
                  Je confirme la création explicite d’un DRAFT versionné.</label>
                @if (!description.trim()) { <small>Sans description, le nom du scénario sera repris comme description du DRAFT.</small> }
                <button type="button" class="primary-button" [disabled]="!canCreateDraft" (click)="createDraft()" eduPilotAction="SCENARIO_CREATE" [securityProject]="project?.id">
                  {{ draftPending ? 'Création en cours…' : definitionFrozen && draftError ? 'Réessayer la même demande' : 'Créer le DRAFT' }}
                </button>
              </div>
            }
          </section>
        }
      }
    </section>
  `,
  styles: [`
    :host{display:block}.deterministic-form{padding:20px;border:1px solid #e1e1e1;border-radius:14px;background:#fff;color:#222}
    h3{margin:0;font-size:18px}.intro,.notice{color:#666;line-height:1.5}.metadata-grid{display:grid;grid-template-columns:1fr 1fr;gap:14px;margin-top:16px}
    label{display:grid;gap:6px;font-weight:600;font-size:13px}.optional,small{font-weight:400;color:#777}.metadata-grid input,.metadata-grid textarea,.step-card input,.step-card select{box-sizing:border-box;width:100%;min-height:42px;border:1px solid #ccc;border-radius:9px;padding:9px 11px;background:#fff;color:#222;font:inherit;font-size:14px}
    textarea{resize:vertical}.steps-heading{display:flex;align-items:center;justify-content:space-between;gap:12px;margin:21px 0 10px}.steps-heading h4,.preview-result h4{margin:0}.steps-heading p{margin:4px 0 0;color:#666;font-size:13px}
    .step-card{position:relative;display:grid;gap:10px;margin:11px 0;padding:15px;border:1px solid #dedede;border-radius:12px}.step-card legend{padding:0 6px;font-weight:650}.parameter-field{margin-top:3px}.step-actions{display:flex;justify-content:flex-end;gap:8px}
    button{min-height:40px;border-radius:999px;padding:8px 15px;font:inherit;font-weight:650;cursor:pointer}.primary-button{border:0;background:#111;color:#fff}.primary-button:hover:not(:disabled){background:#303030}.secondary-button,.icon-button,.remove-button{border:1px solid #ccc;background:#fff;color:#222}.icon-button{min-width:42px;padding:6px}.remove-button{color:#9d2b1f}.primary-button:disabled,button:disabled{opacity:.5;cursor:not-allowed}
    input:focus-visible,textarea:focus-visible,select:focus-visible,button:focus-visible,summary:focus-visible{outline:2px solid #111;outline-offset:3px}.validation-errors,.error-box{color:#9d2b1f}.validation-errors{margin:14px 0;padding:12px 12px 12px 30px;border-radius:10px;background:#fff5f3}.error-box{margin:12px 0;padding:12px;border:1px solid #e5b6ae;border-radius:10px;background:#fff7f5}.error-box p{margin:5px 0 0;font-size:12px}
    .preview-actions{display:flex;align-items:center;gap:12px;flex-wrap:wrap;margin-top:14px}.preview-actions span{color:#666;font-size:13px}.preview-result{margin-top:20px;padding:17px;border:1px solid #d8dfd9;border-radius:13px;background:#fbfdfb}.preview-result header{display:flex;justify-content:space-between;gap:12px}.preview-result header p{margin:5px 0;color:#555}.status-badge{align-self:flex-start;padding:5px 10px;border-radius:999px;background:#e7f3eb;color:#215b35;font-size:12px;font-weight:700}.preview-steps{display:grid;gap:8px;padding-left:24px}.preview-steps li span{display:block;color:#555;margin-top:3px}.diagnostics{padding:10px 12px;border-radius:9px;background:#fff6e5}.diagnostics h5{margin:0 0 5px}.plan-details{margin-top:12px}.plan-details summary{cursor:pointer;font-weight:650}.plan-details li{margin:6px 0}.draft-confirmation{display:grid;gap:9px;margin-top:16px;padding-top:14px;border-top:1px solid #ddd}.draft-confirmation label{display:flex;align-items:flex-start;gap:8px;font-weight:500}.draft-confirmation input{width:18px;height:18px;margin:0}.draft-confirmation small{margin-left:26px}.success-box{padding:12px;border-radius:9px;background:#eaf5ed;color:#215b35}
    @media(max-width:640px){.metadata-grid{grid-template-columns:1fr}.steps-heading{align-items:flex-start;flex-direction:column}.deterministic-form{padding:14px}}
  `]
})
export class DeterministicScenarioFormComponent implements OnChanges, OnDestroy {
  @Input() project?: TestProject;
  @Output() draftCreated = new EventEmitter<DraftFromPreviewReceipt>();

  private readonly api = inject(DeterministicScenarioApiService);
  private readonly projects = inject(TestProjectService);
  private contextGeneration = 0;
  private previewGeneration = 0;
  private capabilityRequest?: Subscription;
  private previewRequest?: Subscription;
  private draftRequest?: Subscription;
  private draftRequestBody?: { previewId: string; businessName: string; businessDescription: string };
  capabilities: DeterministicCapability[] = [];
  catalogConfigurationVersion?: number;
  capabilityState: RequestState = 'idle';
  capabilityError = '';
  capabilityErrorCode = '';
  name = '';
  description = '';
  steps: FormStep[] = [{ capability: '', parameters: {} }];
  previewState: RequestState = 'idle';
  preview?: DeterministicPreviewReceipt;
  submittedSteps: DeterministicScenarioStepInput[] = [];
  previewError = '';
  previewErrorCode = '';
  draftError = '';
  draftErrorCode = '';
  draftPending = false;
  draftConfirmed = false;
  draftReceipt?: DraftFromPreviewReceipt;
  private destroyed = false;

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['project']) this.resetForProject();
  }

  get formErrors(): string[] {
    const errors: string[] = [];
    if (!this.name.trim()) errors.push('Saisissez un nom de scénario.');
    else if (this.name.length > 120) errors.push('Le nom ne peut pas dépasser 120 caractères.');
    if (this.steps.length < 1 || this.steps.length > 25) errors.push('Ajoutez de 1 à 25 étapes.');
    if (!this.steps.some(step => step.capability === 'PAGE_TITLE_VERIFICATION' || step.capability === 'SHELL_VERIFICATION'))
      errors.push('Ajoutez au moins une vérification du titre ou du shell.');
    this.steps.forEach((step, index) => {
      const capability = this.capabilityFor(step);
      if (!capability) { errors.push(`Choisissez une action autorisée pour l’étape ${index + 1}.`); return; }
      for (const parameter of capability.parameters) {
        const value = step.parameters[parameter.id] ?? '';
        if (parameter.required && !value.trim()) errors.push(`Renseignez « ${parameter.label} » à l’étape ${index + 1}.`);
        if (parameter.maxLength > 0 && value.length > parameter.maxLength)
          errors.push(`« ${parameter.label} » à l’étape ${index + 1} dépasse ${parameter.maxLength} caractères.`);
        if (parameter.allowedValues.length && value && !parameter.allowedValues.includes(value))
          errors.push(`La valeur de « ${parameter.label} » à l’étape ${index + 1} n’est plus autorisée par le catalogue.`);
      }
    });
    return errors;
  }

  get canRequestPreview(): boolean {
    return !!this.project?.active && this.capabilityState === 'ready' && this.capabilities.length > 0 &&
      this.formErrors.length === 0 && this.previewState !== 'loading' && !this.draftPending && !this.definitionFrozen;
  }

  get canCreateDraft(): boolean {
    return !!this.preview && this.preview.projectId === this.project?.id && this.previewState === 'ready' &&
      this.draftConfirmed && !this.draftPending && !this.draftReceipt &&
      (!this.draftRequestBody || this.definitionFrozen);
  }

  get definitionFrozen(): boolean { return !!this.draftRequestBody; }

  private resetForProject(): void {
    const generation = ++this.contextGeneration;
    ++this.previewGeneration;
    this.capabilityRequest?.unsubscribe(); this.capabilityRequest = undefined;
    this.previewRequest?.unsubscribe(); this.previewRequest = undefined;
    this.draftRequest?.unsubscribe(); this.draftRequest = undefined;
    this.capabilities = []; this.catalogConfigurationVersion = undefined;
    this.capabilityError = ''; this.capabilityErrorCode = '';
    this.name = ''; this.description = ''; this.steps = [{ capability: '', parameters: {} }];
    this.preview = undefined; this.submittedSteps = []; this.previewError = ''; this.previewErrorCode = '';
    this.draftError = ''; this.draftErrorCode = ''; this.draftPending = false; this.draftConfirmed = false;
    this.draftReceipt = undefined; this.draftRequestBody = undefined;
    if (!this.project?.active) { this.capabilityState = 'idle'; return; }
    const projectId = this.project.id;
    this.capabilityState = 'loading';
    this.capabilityRequest = this.api.capabilities(projectId).subscribe({
      next: response => {
        if (this.destroyed || generation !== this.contextGeneration || projectId !== this.project?.id) return;
        this.capabilities = response.capabilities;
        this.catalogConfigurationVersion = response.catalogConfigurationVersion;
        this.capabilityState = 'ready';
      },
      error: error => {
        if (this.destroyed || generation !== this.contextGeneration || projectId !== this.project?.id) return;
        this.capabilityState = 'error';
        [this.capabilityError, this.capabilityErrorCode] = this.errorText(error, 'Les actions disponibles ne peuvent pas être chargées.');
      }
    });
  }

  capabilityFor(step: FormStep): DeterministicCapability | undefined {
    return this.capabilities.find(capability => capability.id === step.capability);
  }
  parameterValue(step: FormStep, parameterId: string): string {
    return step.parameters[parameterId] ?? '';
  }
  capabilityLabel(id: string): string { return this.capabilities.find(value => value.id === id)?.label ?? 'Action indisponible'; }
  parameterLabel(capabilityId: string, parameterId: string): string {
    return this.capabilities.find(value => value.id === capabilityId)?.parameters.find(value => value.id === parameterId)?.label ?? parameterId;
  }

  addStep(): void { if (!this.definitionFrozen && this.steps.length < 25) { this.steps = [...this.steps, { capability: '', parameters: {} }]; this.onDefinitionChanged(); } }
  removeStep(index: number): void {
    if (this.definitionFrozen) return;
    this.steps = this.steps.filter((_step, stepIndex) => stepIndex !== index);
    this.onDefinitionChanged();
  }
  moveStep(index: number, offset: -1 | 1): void {
    if (this.definitionFrozen) return;
    const target = index + offset;
    if (target < 0 || target >= this.steps.length) return;
    const next = [...this.steps]; [next[index], next[target]] = [next[target], next[index]];
    this.steps = next; this.onDefinitionChanged();
  }
  setCapability(index: number, capabilityId: string): void {
    if (this.definitionFrozen) return;
    this.steps = this.steps.map((step, stepIndex) => stepIndex === index
      ? { capability: this.capabilities.some(value => value.id === capabilityId) ? capabilityId : '', parameters: {} } : step);
    this.onDefinitionChanged();
  }
  setParameter(index: number, parameter: DeterministicCapabilityParameter, value: string): void {
    if (this.definitionFrozen) return;
    this.steps = this.steps.map((step, stepIndex) => stepIndex === index
      ? { ...step, parameters: { ...step.parameters, [parameter.id]: value } } : step);
    this.onDefinitionChanged();
  }

  onDefinitionChanged(): void {
    if (this.definitionFrozen) return;
    ++this.previewGeneration;
    this.previewRequest?.unsubscribe(); this.previewRequest = undefined;
    this.preview = undefined; this.submittedSteps = []; this.previewState = 'idle';
    this.previewError = ''; this.previewErrorCode = ''; this.draftConfirmed = false;
    this.draftReceipt = undefined; this.draftError = ''; this.draftErrorCode = '';
  }

  requestPreview(): void {
    if (!this.canRequestPreview || !this.project) return;
    const projectId = this.project.id;
    const contextGeneration = this.contextGeneration;
    const requestGeneration = ++this.previewGeneration;
    const requestSteps = this.steps.map(step => ({ capability: step.capability, parameters: { ...step.parameters } }));
    this.previewRequest?.unsubscribe();
    this.preview = undefined; this.submittedSteps = []; this.previewError = ''; this.previewErrorCode = '';
    this.draftError = ''; this.draftErrorCode = ''; this.draftConfirmed = false; this.draftReceipt = undefined;
    this.previewState = 'loading';
    this.previewRequest = this.api.createPreview(projectId, {
      name: this.name.trim(), ...(this.description.trim() ? { businessDescription: this.description.trim() } : {}), steps: requestSteps
    }).subscribe({
      next: receipt => {
        if (this.destroyed || contextGeneration !== this.contextGeneration || requestGeneration !== this.previewGeneration || projectId !== this.project?.id) return;
        if (receipt.projectId !== projectId || receipt.assembly.projectId !== projectId ||
            receipt.assembly.catalogConfigurationVersion !== this.catalogConfigurationVersion) {
          this.previewState = 'error'; this.previewError = 'La Preview reçue ne correspond plus au projet ou au catalogue actif.';
          this.previewErrorCode = 'DETERMINISTIC_PREVIEW_CONTEXT_MISMATCH'; return;
        }
        this.preview = receipt; this.submittedSteps = requestSteps; this.previewState = 'ready';
      },
      error: error => {
        if (this.destroyed || contextGeneration !== this.contextGeneration || requestGeneration !== this.previewGeneration || projectId !== this.project?.id) return;
        this.previewState = 'error';
        [this.previewError, this.previewErrorCode] = this.errorText(error, 'La Preview déterministe n’a pas pu être générée.');
      }
    });
  }

  createDraft(): void {
    if (!this.canCreateDraft || !this.preview || !this.project) return;
    const projectId = this.project.id;
    const previewId = this.preview.previewId;
    if (!this.draftRequestBody) this.draftRequestBody = {
      previewId, businessName: this.name.trim(), businessDescription: this.description.trim() || this.name.trim()
    };
    const body = { ...this.draftRequestBody };
    if (body.previewId !== previewId || this.preview.projectId !== projectId) return;
    const contextGeneration = this.contextGeneration;
    this.draftPending = true; this.draftError = ''; this.draftErrorCode = '';
    this.draftRequest = this.api.createDraft(projectId, body).subscribe({
      next: receipt => {
        if (this.destroyed || contextGeneration !== this.contextGeneration || projectId !== this.project?.id) return;
        if (receipt.publicationStatus !== 'DRAFT') {
          this.draftPending = false; this.draftError = 'Le serveur n’a pas retourné un statut DRAFT.';
          this.draftErrorCode = 'DETERMINISTIC_DRAFT_STATUS_INVALID'; return;
        }
        this.draftPending = false; this.draftReceipt = receipt; this.draftCreated.emit(receipt);
      },
      error: error => {
        if (this.destroyed || contextGeneration !== this.contextGeneration || projectId !== this.project?.id) return;
        this.draftPending = false;
        [this.draftError, this.draftErrorCode] = this.errorText(error, 'La création du DRAFT a échoué.');
      }
    });
  }

  private errorText(error: unknown, fallback: string): [string, string] {
    if (error instanceof RobotWorkflowHttpError) {
      const status = error.catalogEligibilityStatus;
      const message = status === 'CATALOG_VALIDATION_OBSOLETE'
        ? 'La validation logique du catalogue est obsolète. Validez la configuration courante pour reprendre la conception, sans Runner.'
        : status === 'CATALOG_CERTIFICATION_EXPIRED'
        ? 'La certification physique V4 a expiré. Une preuve historique peut nécessiter une nouvelle Preview logique ; les opérations techniques exigent une recertification explicite.'
        : status === 'CATALOG_ATTESTATION_INVALID'
          ? 'L’attestation V4 est invalide. Le catalogue ne peut pas être utilisé pour la génération.'
          : error.message || fallback;
      return [status ? `${message} (${status})` : message, error.code];
    }
    return [fallback, 'REQUEST_FAILED'];
  }

  ngOnDestroy(): void {
    this.destroyed = true; this.contextGeneration++; this.previewGeneration++;
    this.capabilityRequest?.unsubscribe(); this.previewRequest?.unsubscribe(); this.draftRequest?.unsubscribe();
  }
}
