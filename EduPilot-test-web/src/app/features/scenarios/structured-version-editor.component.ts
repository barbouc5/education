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
      <button *ngIf="canEdit && status === 'DRAFT' && !plan" type="button" [disabled]="busy" (click)="open()">Modifier le RobotPlan</button>
      <button *ngIf="canEdit && status === 'DRAFT' && !work" type="button" [disabled]="busy" (click)="openAssistant('french')">Modifier en français</button>
      <button *ngIf="canEdit && status === 'DRAFT' && !work" type="button" [disabled]="busy" (click)="openAssistant('steps')">Reprendre dans l’éditeur déterministe</button>
      <section *ngIf="work && document && status === 'DRAFT'" aria-label="Assistant de finalisation des scénarios IA">
        <h4>Assistant de finalisation des scénarios IA</h4>
        <p>Un seul DRAFT, deux modes d’édition. Enregistrez avant une demande IA. Les propositions attendent votre acceptation ; les étapes validées sont conservées.</p>
        <button type="button" [disabled]="busy" (click)="editMode = 'french'">Modifier en français</button>
        <button type="button" [disabled]="busy" (click)="editMode = 'steps'">Éditeur déterministe</button>
        <label>Nom du test <input aria-label="Nom du scénario à finaliser" [(ngModel)]="document.name" (ngModelChange)="changed()" [disabled]="busy || !canEdit" maxlength="120" /></label>
        <div [hidden]="editMode !== 'french'">
          <label>Description française <textarea aria-label="Description française" [(ngModel)]="document.description" (ngModelChange)="changed()" [disabled]="busy || !canEdit" maxlength="4000" rows="5"></textarea></label>
          <button type="button" [disabled]="busy || dirty || !canEdit" (click)="propose('ALL')">Relancer l’IA — proposer sans remplacer</button>
        </div>
        <div [hidden]="editMode !== 'steps'">
          <p>{{ validatedCount }} / {{ document.steps.length }} étapes validées par le BA</p>
          <p *ngIf="!work.catalog.keywords.length" role="alert">Aucun mot-clé compatible disponible dans le catalogue du projet.</p>
          <ol><li *ngFor="let step of document.steps; let i = index; trackBy: trackStep">
            <label>Étape métier {{ i + 1 }} <input [attr.aria-label]="'Description étape ' + (i + 1)" [(ngModel)]="step.description" (ngModelChange)="changed(step)" [disabled]="busy || !canEdit" maxlength="1000" /></label>
            <label>Mot-clé du catalogue V4
              <select [attr.aria-label]="'Mot-clé étape ' + (i + 1)" [ngModel]="step.keywordId" (ngModelChange)="selectKeyword(step, $event)" [disabled]="busy || !canEdit">
                <option [ngValue]="null">Non résolu — choisir une association compatible</option>
                <option *ngFor="let keyword of work.catalog.keywords" [ngValue]="keyword.id">{{ keyword.name }}</option>
              </select>
            </label>
            <p *ngIf="!step.keywordId">Si aucun mot-clé du catalogue ne correspond à cette intention, laissez l’étape non résolue et demandez un mot-clé métier adapté. Aucune association ne sera forcée.</p>
            <label *ngFor="let arg of keywordArguments(step); let j = index">{{ arg.name }} ({{ arg.type }})
              <input [attr.aria-label]="'Étape ' + (i + 1) + ' paramètre ' + arg.name" [(ngModel)]="step.arguments[j]" (ngModelChange)="changed(step)" [attr.maxlength]="arg.maxLength" [disabled]="busy || !canEdit" />
              <small *ngIf="arg.allowedValues.length">Valeurs : {{ arg.allowedValues.join(', ') }}</small>
            </label>
            <p *ngIf="stepError(i)" role="alert">{{ stepError(i) }}</p>
            <p>Origine : {{ step.origin }} · État : {{ step.state }}</p>
            <label><input class="validation-checkbox" type="checkbox" [ngModel]="step.state === 'VALIDATED'" (ngModelChange)="validateStep(step, $event)" [disabled]="busy || !canEdit || !step.keywordId" />Association et paramètres vérifiés par le BA</label>
            <button type="button" [disabled]="busy || !canEdit || i === 0" (click)="moveStep(i, -1)">Monter</button>
            <button type="button" [disabled]="busy || !canEdit || i === document.steps.length - 1" (click)="moveStep(i, 1)">Descendre</button>
            <button type="button" [disabled]="busy || !canEdit" (click)="removeStep(i)">Supprimer l’étape</button>
          </li></ol>
          <button type="button" [disabled]="busy || !canEdit || document.steps.length >= 25" (click)="addStep()">Ajouter une étape</button>
          <button type="button" [disabled]="busy || dirty || !canEdit || validatedCount === document.steps.length" (click)="propose('MISSING')">Compléter les étapes manquantes avec l’IA</button>
        </div>
        <p *ngIf="dirty" role="status">Modifications non enregistrées. Le changement de mode conserve votre saisie.</p>
        <button type="button" [disabled]="busy" (click)="reloadWork()">Recharger le DRAFT sauvegardé</button>
        <button type="button" [disabled]="busy || !canEdit" (click)="saveWork()">Enregistrer le DRAFT / valider les étapes cochées</button>
        <button type="button" [disabled]="busy || dirty || !canEdit || !document.steps.length || validatedCount !== document.steps.length" (click)="compileWork()">Générer le script Robot sans IA</button>
        <p *ngIf="work.compiled">Plan déterministe signé. Poursuivez avec la validation métier, la préparation Robot et la publication ci-dessous.</p>
        <details><summary>Prévisualiser les étapes enregistrables</summary><pre>{{ document | json }}</pre></details>
        <section *ngIf="proposal" aria-label="Proposition IA à accepter">
          <h4>Comparer la proposition IA</h4>
          <p>État du mapping : {{ proposal.mappingStatus }}. Une proposition n’est jamais une validation.</p>
          <p *ngFor="let question of proposal.questions">{{ question }}</p>
          <div class="proposal-comparison"><div><h5>DRAFT sauvegardé</h5><ol><li *ngFor="let step of work.document.steps">{{ step.description }} — {{ keywordName(step) }} — {{ step.arguments.join(', ') }} ({{ step.state }})</li></ol></div>
          <div><h5>Proposition</h5><ol><li *ngFor="let step of proposal.document.steps">{{ step.description }} — {{ keywordName(step) }} — {{ step.arguments.join(', ') }} ({{ step.state }})</li></ol></div></div>
          <button type="button" [disabled]="busy || dirty || !canEdit" (click)="acceptProposal()">Accepter la proposition</button>
          <button type="button" [disabled]="busy" (click)="proposal = undefined">Refuser — conserver le DRAFT</button>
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
  styles: [`:host{display:block;margin:12px 0}label{display:block;margin:8px 0}input{display:block;width:100%;max-width:680px;padding:8px;box-sizing:border-box}button{margin:6px 8px 6px 0}pre{white-space:pre-wrap;overflow-wrap:anywhere}textarea,select{max-width:100%;width:100%;box-sizing:border-box;padding:8px}input.validation-checkbox{display:inline;width:auto}.proposal-comparison{display:flex;flex-wrap:wrap;gap:24px}.proposal-comparison>div{flex:1 1 260px;min-width:0}li{margin-top:12px}`]
})
export class StructuredVersionEditorComponent implements OnChanges, OnDestroy {
  @Input({ required: true }) projectId!: string;
  @Input({ required: true }) scenarioId!: string;
  @Input({ required: true }) versionId!: string;
  @Input({ required: true }) status!: string;
  @Input() autoOpen = false;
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
  editMode: 'french' | 'steps' = 'steps';
  dirty = false;
  get validatedCount(): number { return this.document?.steps.filter(s => s.state === 'VALIDATED').length ?? 0; }
  trackStep(_index: number, step: FinalizationStep): string { return step.id; }
  changed(step?: FinalizationStep): void { this.dirty = true; this.proposal = undefined; if (step) { step.state = 'UNRESOLVED'; step.origin = 'MANUAL'; } }
  keywordArguments(step: FinalizationStep) { return this.work?.catalog.keywords.find(k => k.id === step.keywordId)?.arguments ?? []; }
  keywordName(step: FinalizationStep): string { return this.work?.catalog.keywords.find(k => k.id === step.keywordId)?.name ?? 'Non résolu'; }
  selectKeyword(step: FinalizationStep, id: string | null): void {
    step.keywordId = id; step.arguments = this.keywordArguments(step).map(() => ''); this.changed(step);
  }
  validateStep(step: FinalizationStep, checked: boolean): void { this.changed(); step.state = checked ? 'VALIDATED' : 'UNRESOLVED'; }
  addStep(): void { this.document?.steps.push({id: crypto.randomUUID(),description: '',keywordId: null,arguments: [],origin: 'MANUAL',state: 'UNRESOLVED'}); this.changed(); }
  removeStep(index: number): void { this.document?.steps.splice(index, 1); this.changed(); }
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
  private receiveWork(v: FinalizationView): void {
    this.busy = false;
    if (v.projectId !== this.projectId || v.scenarioId !== this.scenarioId || v.versionId !== this.versionId || v.catalog?.projectId !== this.projectId
        || !Number.isInteger(v.revision) || !/^[0-9a-f]{64}$/.test(v.editToken) || !v.document || !Array.isArray(v.document.steps) || !Array.isArray(v.catalog.keywords)) {
      this.message = 'Réponse de finalisation incohérente. Édition refusée.'; return;
    }
    this.work = v; this.document = structuredClone(v.document); this.dirty = false;
    this.proposal = v.pendingProposal?.revision === v.revision ? v.pendingProposal : undefined;
  }
  stepError(index: number): string {
    return this.message.includes(`STEP_${index + 1}_`) ? 'Cette étape est incomplète ou ses paramètres ne respectent pas la signature du catalogue V4.' : '';
  }
  reloadWork(): void {
    if (this.busy || !this.canEdit || this.dirty && !window.confirm('Abandonner la saisie non enregistrée et recharger le DRAFT ?')) return;
    this.work = undefined; this.document = undefined; this.plan = undefined; this.openAssistant(this.editMode);
  }
  saveWork(): void {
    if (this.busy || !this.canEdit || !this.work || !this.document) return;
    this.busy = true; this.message = '';
    this.api.saveFinalization(this.projectId,this.scenarioId,this.versionId,this.work.revision,this.work.editToken,this.document).pipe(takeUntil(this.cancel$)).subscribe({next: v => this.receiveWork(v),error: e => this.fail(e)});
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
    if (this.busy || this.dirty || !this.canEdit || !this.work) return;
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
    this.busy = false;
    this.message = error instanceof RobotWorkflowHttpError
      ? `${error.code} (HTTP ${error.status}). ${error.status === 409 ? 'Rechargez la version avant de reprendre.' : error.message}`
      : 'La requête a échoué. Aucun succès n’est présumé.';
  }
  ngOnDestroy(): void { this.generation++; this.cancel$.next(); this.cancel$.complete(); }
}
