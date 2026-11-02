import { persistedRobotPlan, sameRobotPlan } from '../../core/models/scenario-provenance.models';
import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, OnChanges, OnDestroy, Output, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Subject, takeUntil } from 'rxjs';
import { RobotPlan } from '../../core/models/robot-scenario.models';
import { DraftFromPreviewReceipt } from '../../core/models/robot-scenario-workflow.models';
import { RobotScenarioWorkflowApiService, StructuredVersionView, FinalizationView, FinalizationDocument, FinalizationProposal, FinalizationStep } from '../../core/services/robot-scenario-workflow-api.service';
import { RobotWorkflowHttpError } from '../../core/services/robot-workflow-http';
import { SecurityContextService } from '../../core/services/security-context.service';

@Component({
  selector: 'app-structured-version-editor', standalone: true, imports: [CommonModule, FormsModule],
  template: `
    <section aria-label="Édition structurée de version">
      <button *ngIf="canEdit && status === 'PUBLISHED'" type="button" [disabled]="busy" (click)="derive()">Créer une nouvelle version</button>
      <details *ngIf="canEdit && status === 'DRAFT' && !plan && !work" class="legacy-edit-action"><summary>Autres modes d’édition</summary>
        <button type="button" [disabled]="busy" (click)="open()">Modifier le RobotPlan</button>
      </details>
      <button *ngIf="canEdit && status === 'DRAFT' && !work" type="button" [disabled]="busy" (click)="openAssistant('steps')">Finaliser ce brouillon</button>
      <section *ngIf="work && document && status === 'DRAFT'" aria-label="Assistant de finalisation des scénarios IA">
        <header class="assistant-header">
          <div><h4>Finaliser le scénario</h4><p class="scenario-name">{{ document.name }}</p></div>
          <details><summary>Détails techniques</summary><p>Scénario : {{ scenarioId }} · Version : {{ versionId }} · Révision : {{ work.revision }}</p>
            <label>Nom du test <input aria-label="Nom du scénario à finaliser" [(ngModel)]="document.name" (ngModelChange)="changed()" [disabled]="busy || !canEdit" maxlength="120" /></label>
            <p>Catalogue V4 : {{ work.catalog.configurationVersion }} · Projet : {{ work.catalog.projectId }}</p>
          </details>
        </header>
        <nav class="mode-tabs" aria-label="Modes de reprise">
          <button type="button" [attr.aria-pressed]="editMode === 'steps'" [disabled]="busy" (click)="editMode = 'steps'">Vérifier les étapes</button>
          <button type="button" [attr.aria-pressed]="editMode === 'french'" [disabled]="busy" (click)="editMode = 'french'">Revoir la description</button>
        </nav>
        <section class="progress-summary" aria-label="Avancement du brouillon">
          <strong>{{ document.steps.length }} étape{{ document.steps.length === 1 ? '' : 's' }}</strong>
          <span>{{ businessConfirmedCount }} confirmée{{ businessConfirmedCount === 1 ? '' : 's' }} par vous</span>
          <span>{{ correctionCount }} association{{ correctionCount === 1 ? '' : 's' }} à corriger</span>
        </section>
        <div [hidden]="editMode !== 'french'">
          <label>Description française <textarea aria-label="Description française" [(ngModel)]="document.description" (ngModelChange)="descriptionChanged()" [disabled]="busy || !canEdit" maxlength="4000" rows="5"></textarea></label>
          <button type="button" [disabled]="busy || dirty || !canEdit" (click)="propose('ALL')">Demander une proposition IA</button>
          <small *ngIf="dirty">Enregistrez vos changements avant de demander une proposition.</small>
        </div>
        <div [hidden]="editMode !== 'steps'">
          <p *ngIf="!work.catalog.keywords.length" role="alert">Aucun mot-clé compatible disponible dans le catalogue du projet.</p>
          <ol class="step-list"><li class="step-card" *ngFor="let step of document.steps; let i = index; trackBy: trackStep">
            <div class="step-heading"><strong>Étape {{ i + 1 }}</strong><span [class.ok]="step.state === 'VALIDATED'" [class.needs-fix]="step.state !== 'VALIDATED'">{{ technicalStatus(step) }}</span></div>
            <label>Ce que vous voulez vérifier <input [attr.aria-label]="'Description étape ' + (i + 1)" [(ngModel)]="step.description" (ngModelChange)="changed(step, 'meaning')" [disabled]="busy || !canEdit" maxlength="1000" /></label>
            <label>Action proposée
              <select [attr.aria-label]="'Mot-clé étape ' + (i + 1)" [ngModel]="step.keywordId" (ngModelChange)="selectKeyword(step, $event)" [disabled]="busy || !canEdit">
                <option [ngValue]="null">Choisir une action compatible</option>
                <option *ngIf="step.keywordId && !keywordFor(step)" [ngValue]="step.keywordId" disabled>Association absente ou inactive dans le catalogue courant</option>
                <option *ngFor="let keyword of work.catalog.keywords" [ngValue]="keyword.id">{{ keyword.name }}</option>
              </select>
            </label>
            <p *ngIf="!keywordFor(step)" class="step-hint">Aucune action n’est associée. Vous pouvez enregistrer le brouillon et y revenir.</p>
            <label *ngFor="let arg of keywordArguments(step); let j = index">{{ arg.name }} ({{ arg.type }})
              <input [attr.aria-label]="'Étape ' + (i + 1) + ' paramètre ' + arg.name" [(ngModel)]="step.arguments[j]" (ngModelChange)="changed(step, 'binding')" [attr.maxlength]="arg.maxLength" [disabled]="busy || !canEdit" />
              <small *ngIf="arg.allowedValues.length">Valeurs : {{ arg.allowedValues.join(', ') }}</small>
            </label>
            <p *ngIf="stepError(i)" role="alert">{{ stepError(i) }}</p>
            <label class="business-confirm"><input type="checkbox" [ngModel]="step.businessConfirmed" (ngModelChange)="confirmBusiness(step, $event)" [disabled]="busy || !canEdit" />Je valide cette étape métier</label>
            <details class="step-details"><summary>Autres actions et détails</summary>
              <p>Identifiant du mot-clé : {{ step.keywordId || 'aucun' }} · Origine : {{ step.origin }} · État technique : {{ step.state }}</p>
              <button type="button" [disabled]="busy || !canEdit || i === 0" (click)="moveStep(i, -1)">Déplacer vers le haut</button>
              <button type="button" [disabled]="busy || !canEdit || i === document.steps.length - 1" (click)="moveStep(i, 1)">Déplacer vers le bas</button>
              <button type="button" [disabled]="busy || !canEdit" (click)="removeStep(i)">Supprimer l’étape</button>
            </details>
          </li></ol>
          <button type="button" [disabled]="busy || !canEdit || document.steps.length >= 25" (click)="addStep()">Ajouter une étape</button>
          <button *ngIf="aiAssistanceCount > 0" type="button" [disabled]="busy || dirty || !canEdit" (click)="propose('MISSING')">Proposer des actions pour les étapes à corriger</button>
        </div>
        <p *ngIf="dirty" role="status">Modifications non enregistrées. Elles sont conservées si vous changez de mode.</p>
        <div class="primary-actions">
          <button type="button" [disabled]="busy || !canEdit" (click)="saveWork()">Enregistrer le brouillon</button>
          <button type="button" [disabled]="busy || dirty || !canEdit || !readyForCompilation" (click)="compileWork()">Valider et générer le script Robot</button>
        </div>
        <p *ngIf="saveNotice" role="status">{{ saveNotice }}</p>
        <p *ngIf="!readyForCompilation" class="compile-help">Pour générer : enregistrez les associations et paramètres, puis confirmez chaque étape métier. Les contrôles techniques sont effectués par le serveur.</p>
        <p *ngIf="work.compiled && provenanceKind === 'HISTORICAL'" role="status">La preuve déterministe est absente ou inexploitable. Si toutes les étapes restent valides, relancez explicitement « Générer le script Robot sans IA » pour établir une preuve fraîche.</p>
        <p *ngIf="work.compiled && provenanceKind !== 'HISTORICAL'">Plan déterministe signé. Poursuivez avec la validation métier, la préparation Robot et la publication ci-dessous.</p>
        <details class="assistant-secondary"><summary>Autres actions</summary>
          <button type="button" [disabled]="busy" (click)="reloadWork()">Recharger le brouillon enregistré</button>
          <details><summary>Afficher les données techniques du brouillon</summary><pre>{{ document | json }}</pre></details>
        </details>
        <section *ngIf="proposal" aria-label="Proposition IA à accepter">
          <h4>Proposition IA disponible</h4>
          <p *ngFor="let question of proposal.questions">{{ question }}</p>
          <p *ngIf="!proposalDiffs.length">Aucune différence exploitable n’a été trouvée. Le brouillon reste inchangé.</p>
          <div *ngIf="proposalDiffs.length" class="proposal-comparison"><div class="comparison-row comparison-header"><strong>Étape</strong><strong>Version actuelle</strong><strong>Proposition IA</strong></div>
            <div class="comparison-row" *ngFor="let diff of proposalDiffs"><strong>{{ diff.description }}</strong><span>{{ diff.current }}</span><span>{{ diff.proposed }}</span></div></div>
          <button type="button" [disabled]="busy || dirty || !canEdit || !proposalDiffs.length" (click)="acceptProposal()">Accepter les changements proposés</button>
          <button type="button" [disabled]="busy" (click)="proposal = undefined">Refuser et garder le brouillon</button>
        </section>
      </section>
      <p *ngIf="busy" role="status">Traitement de la version…</p>
      <p *ngIf="message" role="alert">{{ message }}</p>
      <ng-container *ngIf="plan && !work && status === 'DRAFT'">
        <p *ngIf="view?.origin === 'STRUCTURED_EDIT'">Provenance : édition humaine structurée, réassemblée et signée à nouveau.</p>
        <p *ngIf="view?.sourceVersionId">Version source : {{ view?.sourceVersionId }}</p>
        <p>Révision structurée : une nouvelle validation métier et une préparation Robot seront nécessaires après enregistrement.</p>
        <label>Nom du test <input aria-label="Nom du test" [(ngModel)]="plan.name" maxlength="120" [disabled]="busy || !canEdit" /></label>
        <ol><li *ngFor="let step of plan.steps; let i = index"><strong>{{ step.keyword }}</strong>
          <label *ngFor="let argument of step.arguments; let j = index; trackBy: trackIndex">Argument {{ j + 1 }}
            <input [attr.aria-label]="'Étape ' + (i + 1) + ' argument ' + (j + 1)" [(ngModel)]="step.arguments[j]" [disabled]="busy || !canEdit" />
          </label>
        </li></ol>
        <details><summary>Prévisualiser le RobotPlan</summary><pre>{{ plan | json }}</pre></details>
        <button type="button" [disabled]="busy || !canEdit" (click)="save()">Enregistrer</button>
        <button type="button" [disabled]="busy" (click)="open()">Recharger la version serveur</button>
      </ng-container>
    </section>
  `,
  styles: [`:host{display:block;margin:12px 0}.legacy-edit-action{margin-bottom:8px}.assistant-header,.step-heading,.progress-summary,.primary-actions,.mode-tabs{display:flex;align-items:center;gap:12px;flex-wrap:wrap}.assistant-header{justify-content:space-between}.assistant-header h4{margin-bottom:4px}.scenario-name{margin-top:0}.progress-summary{padding:12px 16px;background:#f6f7f8;border-radius:10px}.mode-tabs{margin:12px 0}.mode-tabs [aria-pressed=true]{font-weight:700;border-bottom:2px solid #222}.step-list{padding-left:22px}.step-card{margin:12px 0;padding:16px;border:1px solid #d9dde2;border-radius:10px;list-style-position:outside}.step-heading{justify-content:space-between}.ok{color:#176b3a}.needs-fix,.compile-help{color:#8b4a00}.step-hint{color:#59636e}.business-confirm{display:flex;align-items:center;gap:8px;margin-top:12px}.business-confirm input{width:auto}.step-details,.assistant-secondary{margin-top:12px}.primary-actions{margin-top:16px}.primary-actions button:first-child{font-weight:700}.proposal-comparison{display:grid;gap:8px;margin:12px 0}.comparison-row{display:grid;grid-template-columns:minmax(120px,1fr) minmax(0,1fr) minmax(0,1fr);gap:12px;padding:10px;border-bottom:1px solid #e0e3e7}.comparison-row>*{min-width:0;overflow-wrap:anywhere}label{display:block;margin:8px 0}input{display:block;width:100%;max-width:680px;padding:8px;box-sizing:border-box}button{margin:6px 8px 6px 0}pre{white-space:pre-wrap;overflow-wrap:anywhere}textarea,select{max-width:100%;width:100%;box-sizing:border-box;padding:8px}@media(max-width:640px){.comparison-row{grid-template-columns:1fr}.comparison-header{display:none}}`]
})
export class StructuredVersionEditorComponent implements OnChanges, OnDestroy {
  @Input({ required: true }) projectId!: string;
  @Input({ required: true }) scenarioId!: string;
  @Input({ required: true }) versionId!: string;
  @Input({ required: true }) status!: string;
  @Input() autoOpen = false;
  @Input() provenanceKind?: string;
  @Output() versionCreated = new EventEmitter<DraftFromPreviewReceipt>();
  @Output() saved = new EventEmitter<void>();
  private readonly api = inject(RobotScenarioWorkflowApiService);
  private readonly security = inject(SecurityContextService);
  private readonly cancel$ = new Subject<void>();
  private generation = 0;
  private command?: { editToken: string; idempotencyKey: string; plan?: RobotPlan };
  private deriveCommand?: { editToken: string; idempotencyKey: string };
  work?: FinalizationView;
  document?: FinalizationDocument;
  proposal?: FinalizationProposal;
  saveNotice = '';
  editMode: 'french' | 'steps' = 'steps';
  dirty = false;
  get businessConfirmedCount(): number { return this.document?.steps.filter(s => s.businessConfirmed === true).length ?? 0; }
  get validatedCount(): number { return this.document?.steps.filter(s => s.state === 'VALIDATED').length ?? 0; }
  get aiAssistanceCount(): number { return this.document?.steps.filter(s => s.origin !== 'MANUAL' && (s.keywordId === null || s.state !== 'VALIDATED')).length ?? 0; }
  get associatedCount(): number { return this.document?.steps.filter(s => !!this.keywordFor(s)).length ?? 0; }
  get correctionCount(): number { return this.document?.steps.filter(s => s.state !== 'VALIDATED' || !this.keywordFor(s)).length ?? 0; }
  get readyForCompilation(): boolean { return !!this.document?.steps.length && this.businessConfirmedCount === this.document.steps.length
    && this.associatedCount === this.document.steps.length
    && this.validatedCount === this.document.steps.length; }
  get proposalDiffs(): { description: string; current: string; proposed: string }[] {
    if (!this.work || !this.proposal) return [];
    const currentSteps = this.work.document.steps, proposedSteps = this.proposal.document.steps;
    const count = Math.max(currentSteps.length, proposedSteps.length), differences: { description: string; current: string; proposed: string }[] = [];
    for (let index = 0; index < count; index++) {
      const current = currentSteps[index], proposed = proposedSteps[index];
      const describe = (step?: FinalizationStep) => step
        ? `${step.description} — ${this.keywordName(step)}${step.arguments.length ? ` (${step.arguments.join(', ')})` : ''}` : 'Aucune étape';
      const currentText = describe(current), proposedText = describe(proposed);
      if (currentText !== proposedText) differences.push({description: `Étape ${index + 1}`, current: currentText, proposed: proposedText});
    }
    return differences;
  }
  trackStep(_index: number, step: FinalizationStep): string { return step.id; }
  changed(step?: FinalizationStep, aspect: 'meaning' | 'binding' | 'business' = 'binding'): void {
    this.dirty = true; this.proposal = undefined; this.saveNotice = '';
    if (step) {
      if (aspect === 'meaning') { step.businessConfirmed = false; if (step.state === 'VALIDATED') step.state = 'REVALIDATION_REQUIRED'; }
      else if (aspect === 'binding' && step.state === 'VALIDATED') step.state = 'UNRESOLVED';
      step.origin = 'MANUAL';
    }
  }
  descriptionChanged(): void {
    this.dirty = true; this.proposal = undefined; this.saveNotice = '';
    this.document?.steps.forEach(step => { step.businessConfirmed = false; if (step.state === 'VALIDATED') step.state = 'REVALIDATION_REQUIRED'; });
  }
  // The finalization endpoint serializes ProjectRobotKeyword, sourced by
  // findActiveByProjectId(); unlike the admin catalog DTO it has no `active` field.
  // Membership in this scoped snapshot is the active/authorized check.
  keywordFor(step: FinalizationStep) { return this.work?.catalog.keywords.find(k => k.id === step.keywordId); }
  requiredArgumentsPresent(step: FinalizationStep): boolean {
    const keyword = this.keywordFor(step);
    return !!keyword && step.arguments?.length === (keyword.arguments ?? []).length
      && step.arguments.every(value => typeof value === 'string' && value.trim().length > 0);
  }
  keywordArguments(step: FinalizationStep) { return this.keywordFor(step)?.arguments ?? []; }
  keywordName(step: FinalizationStep): string { return this.keywordFor(step)?.name ?? 'Non résolu'; }
  technicalStatus(step: FinalizationStep): string {
    if (!this.keywordFor(step)) return 'Action à choisir';
    if (!this.requiredArgumentsPresent(step)) return 'Complétez les paramètres';
    if (step.state === 'VALIDATED') return 'Association et paramètres vérifiés';
    return this.dirty ? 'À enregistrer pour vérification automatique' : 'Association ou paramètres à corriger';
  }
  selectKeyword(step: FinalizationStep, id: string | null): void {
    step.keywordId = id; step.arguments = this.keywordArguments(step).map(() => ''); this.changed(step, 'binding');
  }
  confirmBusiness(step: FinalizationStep, confirmed: boolean): void { this.changed(step, 'business'); step.businessConfirmed = confirmed; }
  addStep(): void { this.document?.steps.push({id: crypto.randomUUID(),description: '',keywordId: null,arguments: [],origin: 'MANUAL',state: 'UNRESOLVED',businessConfirmed:false}); this.changed(); }
  removeStep(index: number): void {
    if (!this.document || !window.confirm(`Supprimer l’étape ${index + 1} ?`)) return;
    this.document.steps.splice(index, 1); this.changed();
  }
  moveStep(index: number, delta: number): void {
    if (!this.document || index + delta < 0 || index + delta >= this.document.steps.length) return;
    const [step] = this.document.steps.splice(index, 1); this.document.steps.splice(index + delta, 0, step); this.changed();
  }
  openAssistant(mode: 'french' | 'steps'): void {
    if (this.busy || !this.canEdit || this.status !== 'DRAFT') return;
    this.editMode = mode;
    if (this.work) return;
    if (this.plan && this.view && !sameRobotPlan(this.plan, this.view.plan)) {
      this.message = 'Enregistrez les modifications du RobotPlan avant de changer d’éditeur.'; return;
    }
    this.busy = true; this.message = '';
    this.api.getFinalization(this.projectId, this.scenarioId, this.versionId).pipe(takeUntil(this.cancel$)).subscribe({next: v => this.receiveWork(v),error: e => this.fail(e)});
  }
  private receiveWork(v: FinalizationView): boolean {
    this.busy = false;
    if (v.projectId !== this.projectId || v.scenarioId !== this.scenarioId || v.versionId !== this.versionId || v.catalog?.projectId !== this.projectId
        || !Number.isInteger(v.revision) || !/^[0-9a-f]{64}$/.test(v.editToken) || !v.document || !Array.isArray(v.document.steps) || !Array.isArray(v.catalog.keywords)) {
      this.message = 'Réponse de finalisation incohérente. Édition refusée.'; return false;
    }
    this.work = v; this.document = structuredClone(v.document); this.saveNotice = '';
    // Older API/document payloads omit businessConfirmed; absence always means unconfirmed.
    this.document.steps.forEach(step => { step.businessConfirmed = step.businessConfirmed === true; });
    this.dirty = false;
    this.proposal = v.pendingProposal?.revision === v.revision ? v.pendingProposal : undefined;
    return true;
  }
  stepError(index: number): string {
    if (this.message.includes(`STEP_${index + 1}_BUSINESS_CONFIRMATION_REQUIRED`)) return 'Confirmez que cette étape correspond toujours à l’intention métier.';
    if (this.message.includes(`STEP_${index + 1}_VALIDATION_REQUIRED`)) return 'Revérifiez l’association Robot et ses paramètres.';
    if (this.message.includes(`STEP_${index + 1}_UNRESOLVED`)) return 'Choisissez un mot-clé Robot V4 valide.';
    if (this.message.includes(`STEP_${index + 1}_ARGUMENTS_INVALID`)) return 'Les paramètres ne respectent pas la signature du catalogue V4.';
    return '';
  }
  reloadWork(): void {
    if (this.busy || !this.canEdit || this.dirty && !window.confirm('Abandonner la saisie non enregistrée et recharger le DRAFT ?')) return;
    this.work = undefined; this.document = undefined; this.plan = undefined; this.openAssistant(this.editMode);
  }
  saveWork(): void {
    if (this.busy || !this.canEdit || !this.work || !this.document) return;
    this.busy = true; this.message = ''; this.saveNotice = '';
    this.api.saveFinalization(this.projectId,this.scenarioId,this.versionId,this.work.revision,this.work.editToken,this.document).pipe(takeUntil(this.cancel$)).subscribe({next: v => {
      if (this.receiveWork(v)) this.saveNotice = 'Brouillon enregistré. Les associations et paramètres ont été vérifiés par le serveur.';
    },error: e => this.fail(e)});
  }
  propose(mode: 'ALL' | 'MISSING'): void {
    if (this.busy || this.dirty || !this.canEdit || !this.work) return;
    this.busy = true; this.message = '';
    this.api.proposeFinalization(this.projectId,this.scenarioId,this.versionId,this.work.revision,this.work.editToken,mode).pipe(takeUntil(this.cancel$)).subscribe({next: p => {
      this.busy = false;
      if (p.revision !== this.work?.revision || !p.id || !p.document || !Array.isArray(p.document.steps)) { this.message = 'Proposition incohérente.'; return; }
      this.proposal = p;
    },error: e => this.fail(e)});
  }
  acceptProposal(): void {
    if (this.busy || this.dirty || !this.canEdit || !this.work || !this.proposal) return;
    this.busy = true; this.message = '';
    this.api.acceptFinalization(this.projectId,this.scenarioId,this.versionId,this.work.revision,this.work.editToken,this.proposal.id).pipe(takeUntil(this.cancel$)).subscribe({next: v => this.receiveWork(v),error: e => this.fail(e)});
  }
  compileWork(): void {
    if (this.busy || this.dirty || !this.canEdit || !this.work || !this.readyForCompilation) return;
    this.busy = true; this.message = '';
    this.api.compileFinalization(this.projectId,this.scenarioId,this.versionId,this.work.revision,this.work.editToken).pipe(takeUntil(this.cancel$)).subscribe({next: v => {
      this.receiveWork(v); if (this.work === v && v.compiled) this.saved.emit();
    },error: e => this.fail(e)});
  }
  view?: StructuredVersionView;
  plan?: RobotPlan;
  busy = false;
  message = '';
  get canEdit(): boolean { return this.security.can('SCENARIO_UPDATE', this.projectId); }
  trackIndex(index: number): number { return index; }
  ngOnChanges(): void {
    this.cancel$.next(); this.generation++; this.busy = false; this.plan = undefined; this.view = undefined;
    this.work = undefined; this.document = undefined; this.proposal = undefined; this.dirty = false;
    this.command = undefined; this.deriveCommand = undefined; this.message = '';
    this.security.ensure(this.projectId);
    if (this.autoOpen && this.status === 'DRAFT') this.openAssistant('steps');
  }
  open(): void {
    if (this.busy || !this.canEdit) return;
    this.busy = true; this.message = ''; const generation = this.generation;
    this.api.getStructuredVersion(this.projectId, this.scenarioId, this.versionId).pipe(takeUntil(this.cancel$)).subscribe({
      next: view => {
        if (generation !== this.generation) return;
        this.busy = false;
        if (view.projectId !== this.projectId || view.scenarioId !== this.scenarioId || view.versionId !== this.versionId
            || view.status !== this.status || !persistedRobotPlan(JSON.stringify(view.plan)) || !/^[0-9a-f]{64}$/.test(view.editToken)) {
          this.message = 'Réponse de version incohérente. Édition refusée.'; return;
        }
        this.view = view; this.plan = JSON.parse(JSON.stringify(view.plan)) as RobotPlan; this.command = undefined;
        if (this.autoOpen && this.plan.steps.length === 0) this.openAssistant('steps');
      }, error: error => this.fail(error)
    });
  }
  derive(): void {
    if (this.busy || !this.canEdit || this.status !== 'PUBLISHED') return;
    this.busy = true; this.message = ''; const generation = this.generation;
    // Keep the command across an ambiguous transport failure: a retry must not create a V3.
    this.api.getStructuredVersion(this.projectId, this.scenarioId, this.versionId).pipe(takeUntil(this.cancel$)).subscribe({
      next: view => {
        if (generation !== this.generation) return;
        if (view.projectId !== this.projectId || view.scenarioId !== this.scenarioId || view.versionId !== this.versionId
            || view.status !== 'PUBLISHED' || !/^[0-9a-f]{64}$/.test(view.editToken)) {
          this.busy = false; this.message = 'Version source incohérente.'; return;
        }
        this.deriveCommand ??= { editToken: view.editToken, idempotencyKey: crypto.randomUUID() };
        this.api.deriveVersion(this.projectId, this.scenarioId, this.versionId, this.deriveCommand).pipe(takeUntil(this.cancel$)).subscribe({
          next: receipt => {
            if (generation !== this.generation) return;
            this.busy = false;
            if (receipt.scenarioId !== this.scenarioId || receipt.versionId === this.versionId || receipt.publicationStatus !== 'DRAFT') {
              this.message = 'Réponse de création incohérente.'; return;
            }
            this.versionCreated.emit(receipt);
          }, error: error => this.fail(error)
        });
      }, error: error => this.fail(error)
    });
  }
  save(): void {
    if (this.busy || !this.canEdit || this.status !== 'DRAFT' || !this.plan || !this.view) return;
    const plan = JSON.parse(JSON.stringify(this.plan)) as RobotPlan;
    if (!this.command || JSON.stringify(this.command.plan) !== JSON.stringify(plan))
      this.command = { editToken: this.view.editToken, idempotencyKey: crypto.randomUUID(), plan };
    this.busy = true; this.message = ''; const generation = this.generation;
    this.api.saveStructuredVersion(this.projectId, this.scenarioId, this.versionId, this.command).pipe(takeUntil(this.cancel$)).subscribe({
      next: view => {
        if (generation !== this.generation) return;
        this.busy = false;
        if (view.projectId !== this.projectId || view.scenarioId !== this.scenarioId || view.versionId !== this.versionId
            || view.status !== 'DRAFT' || !persistedRobotPlan(JSON.stringify(view.plan)) || !sameRobotPlan(view.plan, plan)) {
          this.message = 'Réponse d’enregistrement incohérente. Rechargez la version.'; return;
        }
        this.view = view; this.command = undefined; this.saved.emit();
      }, error: error => this.fail(error)
    });
  }
  private fail(error: unknown): void {
    this.busy = false; this.saveNotice = '';
    this.message = error instanceof RobotWorkflowHttpError
      ? `${error.code} (HTTP ${error.status}). ${error.status === 409 ? 'Rechargez la version avant de reprendre.' : error.message}`
      : 'La requête a échoué. Aucun succès n’est présumé.';
  }
  ngOnDestroy(): void { this.generation++; this.cancel$.next(); this.cancel$.complete(); }
}
