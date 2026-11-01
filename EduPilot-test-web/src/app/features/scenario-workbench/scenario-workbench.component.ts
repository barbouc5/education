import { FinalizationSeed, RobotScenarioWorkflowApiService } from '../../core/services/robot-scenario-workflow-api.service';
import { workbenchProblem } from './scenario-workbench.state';
import { SecurityActionDirective } from '../../shared/ui/security-action.directive';
import { FrenchDatePipe } from '../../shared/ui/french-date.pipe';
import { CommonModule } from '@angular/common';
import { AfterViewChecked, Component, DoCheck, ElementRef, EventEmitter, HostListener, Injector, Input, OnDestroy, OnInit, Output, ViewChild, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Subscription, timer } from 'rxjs';
import { ProjectContextService } from '../../core/services/project-context.service';
import { RobotPlanPreviewApiService } from '../../core/services/robot-plan-preview-api.service';
import { PageHeaderComponent } from '../../shared/ui/page-header.component';
import { PreviewAnalysisComponent } from './preview-analysis.component';
import { ScenarioWorkbenchSession } from './scenario-workbench.state';
import { DraftFromPreviewReceipt, RobotPlanPreviewAnalysis } from '../../core/models/robot-scenario-workflow.models';
import { RobotPlanAssemblyResult } from '../../core/models/robot-specification.models';

@Component({
  selector: 'app-scenario-workbench',
  standalone: true,
  imports: [SecurityActionDirective, CommonModule, FrenchDatePipe, FormsModule, RouterLink, PageHeaderComponent, PreviewAnalysisComponent],
  template: `
    @if (!embedded) { <app-page-header eyebrow="Atelier de scénarios" title="Comprendre un scénario métier"
      subtitle="Décrivez votre besoin, puis examinez la compréhension IA et son assemblage Robot dans une même preview.">
    </app-page-header> }

    @if (!embedded) { <section class="glass-panel context-panel" aria-labelledby="workbench-project-title">
      <h3 id="workbench-project-title">Projet courant</h3>
      @if (session.project; as project) {
        <p><strong>{{ project.name }}</strong> · {{ project.technicalKey }}</p>
        @if (!project.active) { <p class="warning">Ce projet est inactif. Sélectionnez un projet actif dans Workflow Center.</p> }
      } @else { <p>Sélectionnez un projet dans Workflow Center pour demander une preview.</p> }
      <p class="muted">Aucun environnement n’est nécessaire pour cette analyse.</p>
      <p class="muted">En Compose local, l’accès Preview/DRAFT utilise les permissions de développement configurées côté serveur.</p>
    </section> }

    <div id="workbench-form-content" class="creation-form-content" [hidden]="!creationFormOpen">
    <form class="glass-panel editor" (ngSubmit)="generate()" [attr.aria-busy]="session.state.kind === 'loading'">
      <label for="workbench-description">Description métier</label>
      <textarea id="workbench-description" name="businessRequest" rows="8" required minlength="10" maxlength="4000"
        [ngModel]="session.text" (ngModelChange)="session.setText($event)"
        [attr.aria-invalid]="session.text.length > 0 && !session.validText"
        aria-describedby="workbench-help workbench-count workbench-validation"
        placeholder="Exemple : ouvrir la page des élèves, vérifier le shell EduPilot puis vérifier le titre de la page."></textarea>
      <div class="editor-meta">
        <p id="workbench-help">Entre 10 et 4 000 caractères, avec au moins 10 caractères après retrait des espaces aux extrémités.</p>
        <span id="workbench-count">{{ session.text.length }} / 4 000</span>
      </div>
      <p id="workbench-validation" class="validation-message" aria-live="polite">
        @if (session.text.length > 0 && !session.validText) { Précisez la description pour respecter ces limites. }
      </p>
      <button type="submit" class="primary-button" [class.is-loading]="session.state.kind === 'loading'"
        [disabled]="!session.canGenerate || finalizationBusy" [attr.aria-busy]="session.state.kind === 'loading'" [attr.aria-describedby]="session.state.kind === 'loading' ? 'workbench-loading' : 'workbench-scope-note'" eduPilotAction="SCENARIO_CREATE" [securityProject]="session.project?.id">
        {{ session.state.kind === 'loading' ? 'Analyse en cours…' : 'Demander une preview IA' }}
      </button>
      <p class="muted scope-note" id="workbench-scope-note">Un résultat métier exploitable est conservé en DRAFT. Retrouvez-le dans la liste pour le finaliser. Aucune publication ni exécution n’est déclenchée.</p>
    </form>

    <section #feedback class="feedback" tabindex="-1" aria-labelledby="workbench-state-title"
      [attr.data-state]="session.state.kind" [attr.aria-busy]="session.state.kind === 'loading'">
      <div aria-live="polite" aria-atomic="true">
        <h3 id="workbench-state-title">{{ stateTitle }}</h3>
        @if (session.state.kind === 'empty') {
          <p>{{ session.state.notice || 'Aucune analyse pour le contenu et le projet courants.' }}</p>
        }
        @if (session.state.kind === 'loading') {
          <p id="workbench-loading">Une seule demande est en cours. Modifier le texte ou le projet annulera l’affichage de cette demande.</p>
        }
        @if (session.state.kind === 'assembled') {
          <p>La compréhension et le RobotPlan ci-dessous proviennent de la même analyse.</p>
        }
        @if (session.state.kind === 'refused') {
          <p>Examinez les diagnostics et les questions ci-dessous. Aucune preview consommable n’a été créée.</p>
        }
        @if (session.state.kind === 'expired') {
          <p class="warning">Cette preview n’est plus utilisable. Demandez explicitement une nouvelle analyse si nécessaire.</p>
          @if (preview) { <p>Le résultat reste affiché pour consultation, avec son état expiré.</p> }
        }
      </div>
      @if (session.state.kind === 'error') {
        <div class="error-panel" role="alert">
          <p>{{ session.state.problem.message }}</p>
          @if (session.state.problem.code) { <p>Code : <code>{{ session.state.problem.code }}</code> (HTTP {{ session.state.problem.status }})</p> }
          @if (session.state.problem.catalogEligibilityStatus) { <p>Éligibilité V4 : {{ session.state.problem.catalogEligibilityStatus }}</p> }
        </div>
      }
      @if (session.state.kind === 'refused') { <p class="muted">Code : {{ session.state.refusal.code }} (HTTP 409)</p> }
    </section>
    </div>

    @if (analysis; as currentAnalysis) {
      @if (assembly; as currentAssembly) {
        <section class="preview-assembly-card" [class.parent-collapsed]="!previewParentOpen">
          <button type="button" class="preview-parent-toggle" (click)="previewParentOpen = !previewParentOpen"
            [attr.aria-expanded]="previewParentOpen" aria-controls="preview-assembly-content">
            <span class="parent-chevron" aria-hidden="true">{{ previewParentOpen ? '⌄' : '›' }}</span>
            <span class="parent-heading">
              <span class="parent-title">Preview assemblée</span>
              <span class="parent-subtitle">
                @if (preview; as receipt) {
                  {{ session.state.kind === 'expired' ? 'Expiration atteinte' : 'Expiration serveur' }} :
                  <time [attr.datetime]="receipt.expiresAt">{{ receipt.expiresAt | frenchDate }}</time>
                } @else { Expiration serveur indisponible }
              </span>
            </span>
            <span class="disclosure-status" [attr.data-tone]="currentAssembly.status === 'ASSEMBLED' ? 'success' : 'danger'">{{ currentAssembly.status }}</span>
          </button>
          <div id="preview-assembly-content" class="preview-assembly-content">
            <app-preview-analysis [analysis]="currentAnalysis" [assembly]="currentAssembly" [refusal]="refusalDetails"
              [parentCollapsed]="!previewParentOpen" />
            <aside class="scope-note glass-panel">L’assemblage ne vaut ni validation métier, ni permission de publication ou d’exécution.</aside>
          </div>
        </section>
      }
    }
    <p *ngIf="finalizationBusy" role="status">Enregistrement du DRAFT…</p>
    <p *ngIf="finalizationMessage" role="status">{{ finalizationMessage }}</p>
    <span id="preview-parent-closed-hint" class="visually-hidden">Ouvrez la carte « Preview assemblée » pour accéder aux sections.</span>
  `,
  styles: [`
    :host { display: grid; grid-template-columns: minmax(0, 1fr); min-width: 0; gap: 18px; }
    .creation-form-content { display: grid; grid-template-columns: minmax(0, 1fr); gap: 12px; }
    .creation-form-content[hidden] { display: none !important; }
    .context-panel, .editor, aside { padding: 22px; }
    .context-panel h3 { margin-top: 0; }
    .muted { color: var(--color-text-secondary); }
    label { display: block; font-weight: 700; margin-bottom: 0; }
    textarea { width: 100%; min-height: 180px; padding: 14px; resize: vertical; line-height: 1.5;
      border: 1px solid var(--color-border-separator); border-radius: 12px; background: var(--color-surface); color: inherit; }
    textarea:focus-visible, a:focus-visible { outline: 2px solid var(--color-accent-indigo); outline-offset: 4px; }
    button:focus-visible, .feedback:focus {
      outline: 2px solid #111; outline-offset: 4px; }
    .editor { display: grid; grid-template-columns: minmax(0, 1fr); gap: 8px; }
    .editor > p { margin: 0; }
    .editor-meta { display: flex; align-items: baseline; justify-content: space-between; gap: 12px; margin: 0;
      font-size: 13px; color: var(--color-text-secondary); }
    .editor-meta p { flex: 1; margin: 0; }
    .editor-meta span { white-space: nowrap; }
    .validation-message { color: var(--color-status-danger-text); margin: 0; }
    .editor .primary-button { min-height: 44px; margin: 0; }
    button:disabled { cursor: not-allowed; opacity: .55; }
    .scope-note { font-size: 14px; line-height: 1.5; }
    .feedback { padding: 12px 4px; border-radius: 8px; }
    .feedback h3 { margin: 0; } .feedback p { margin-bottom: 0; }
    .warning { color: var(--color-status-warning-text); }
    .preview-assembly-card { background: var(--color-surface); border: 1px solid var(--color-border-separator); border-radius: 18px; padding: 18px; }
    .preview-parent-toggle { width: 100%; display: flex; align-items: center; gap: 14px; border: 0; background: transparent; color: inherit;
      text-align: left; cursor: pointer; padding: 4px; }
    .preview-parent-toggle:focus-visible { outline: 2px solid #111; outline-offset: 4px; border-radius: 10px; }
    .parent-chevron { width: 24px; flex: 0 0 24px; font-size: 26px; line-height: 1; text-align: center; }
    .parent-heading { display: grid; gap: 4px; flex: 1; min-width: 0; }
    .parent-title { font-size: 18px; font-weight: 750; }
    .parent-subtitle { color: var(--color-text-secondary); font-size: 13px; overflow-wrap: anywhere; }
    .preview-assembly-content { display: grid; grid-template-columns: minmax(0, 1fr); gap: 13px; margin-top: 18px; }
    .parent-collapsed .preview-assembly-content { margin-top: 14px; }
    .temporarily-disabled { pointer-events: none; cursor: default !important; opacity: .9; }
    .visually-hidden { position: absolute; width: 1px; height: 1px; padding: 0; margin: -1px; overflow: hidden; clip: rect(0,0,0,0); white-space: nowrap; border: 0; }
    .error-panel { padding: 14px; border: 1px solid var(--color-status-danger-text); border-radius: 12px;
      background: var(--color-status-danger-bg); color: var(--color-status-danger-text); }
    @media (max-width: 600px) { .editor-meta { flex-direction: column; gap: 0; } }
  `]
})
export class ScenarioWorkbenchComponent implements OnInit, OnDestroy, DoCheck, AfterViewChecked {
  @Input() embedded = false;
  @Input() creationFormOpen = true;
  @Output() draftCreated = new EventEmitter<DraftFromPreviewReceipt>();
  readonly session = new ScenarioWorkbenchSession(inject(RobotPlanPreviewApiService), undefined, () => this.keepDraft());
  finalizationBusy = false;
  finalizationMessage = '';
  private readonly drafts = new Map<string, { command: {id: string; name: string; description: string; steps: FinalizationSeed[]}; receipt?: DraftFromPreviewReceipt }>();
  private readonly injector = inject(Injector);
  private keepDraft(): void {
    const project = this.session.project;
    if (this.finalizationBusy || !project?.active || !this.session.validText || !this.analysis) return;
    const description = this.session.text;
    const steps = this.analysis.understanding.steps.map((step,index) => {
      const mapped = this.analysis?.mappingDiagnostics.find(d => d.stepIndex === index);
      const assembled = this.assembly;
      const trace = assembled?.status === 'ASSEMBLED' ? assembled.traces.find(t => t.businessStepIndex === index) : undefined;
      const instruction = assembled?.status === 'ASSEMBLED' && trace ? assembled.plan.steps[trace.robotStepIndex] : undefined;
      return {id: crypto.randomUUID(),description: [step.action,step.assertion].filter(Boolean).join(' — ') || 'Étape à préciser',
        keywordName: instruction?.keyword ?? mapped?.keywordName ?? null,arguments: instruction?.arguments ?? mapped?.capability?.arguments ?? step.data};
    });
    let draft = this.drafts.get(project.id);
    if (!draft) {
      draft = {command: {id: crypto.randomUUID(),name: description.trim().replace(/\s+/g,' ').slice(0,120),description,steps}};
      this.drafts.set(project.id,draft);
    }
    const entry = draft;
    const api = this.injector.get(RobotScenarioWorkflowApiService);
    this.finalizationBusy = true; this.finalizationMessage = '';
    const failed = (error: unknown) => {
      this.finalizationBusy = false;
      if (this.session.project?.id === project.id) {
        const problem = workbenchProblem(error);
        this.finalizationMessage = 'DRAFT non enregistré : ' + problem.message + (problem.code ? ` (${problem.code}, HTTP ${problem.status})` : '') + ' Le DRAFT existant est conservé. Le résultat reste affiché ; réessayez la preview pour reprendre l’enregistrement.';
      }
    };
    const propose = (receipt: DraftFromPreviewReceipt) => {
      this.subscriptions.add(api.getFinalization(project.id,receipt.scenarioId,receipt.versionId).subscribe({next: work => {
        if (work.projectId !== project.id || work.scenarioId !== receipt.scenarioId || work.versionId !== receipt.versionId) { failed(new Error('Invalid scope')); return; }
        this.subscriptions.add(api.importFinalizationPreview(project.id,receipt.scenarioId,receipt.versionId,work.revision,work.editToken,description,steps).subscribe({next: () => {
          this.finalizationBusy = false;
          if (this.session.project?.id === project.id) this.finalizationMessage = 'Nouvelle proposition conservée sur le même DRAFT. Cliquez sur « Finaliser » dans la liste pour la comparer et l’accepter ou la refuser.';
        },error: failed}));
      },error: failed}));
    };
    if (entry.receipt) { propose(entry.receipt); return; }
    this.subscriptions.add(api.createFinalizationDraft(project.id,entry.command).subscribe({next: receipt => {
      this.finalizationBusy = false;
      if (receipt.scenarioId !== entry.command.id || receipt.publicationStatus !== 'DRAFT') { failed(new Error('Invalid receipt')); return; }
      entry.receipt = receipt;
      if (this.session.project?.id !== project.id) return;
      this.finalizationMessage = 'DRAFT enregistré. Cliquez sur « Finaliser » dans la liste des scénarios pour le compléter.';
      this.draftCreated.emit(receipt);
      if (entry.command.description !== description || JSON.stringify(entry.command.steps.map(({id,...step}) => step)) !== JSON.stringify(steps.map(({id,...step}) => step))) { this.finalizationBusy = true; propose(receipt); }
    },error: failed}));
  }
  private readonly context = inject(ProjectContextService);
  private readonly subscriptions = new Subscription();
  private focusOutcome = false;
  @ViewChild('feedback', { static: true }) feedback!: ElementRef<HTMLElement>;
  previewParentOpen = true;
  private lastAnalysis?: RobotPlanPreviewAnalysis;
  private lastAssembly?: RobotPlanAssemblyResult;

  ngOnInit(): void {
    this.subscriptions.add(this.context.project$.subscribe(project => this.session.setProject(project)));
    this.subscriptions.add(timer(1000, 1000).subscribe(() => this.session.refreshExpiration()));
  }
  generate(): void {
    if (!this.session.canGenerate || this.finalizationBusy) return;
    this.finalizationMessage = '';
    this.focusOutcome = true;
    this.session.generate();
  }
  get preview() {
    const state = this.session.state;
    return state.kind === 'assembled' || state.kind === 'expired' ? state.preview : undefined;
  }
  get analysis() {
    return this.session.state.kind === 'refused' ? this.session.state.refusal.analysis : this.preview?.analysis;
  }
  get assembly() {
    return this.session.state.kind === 'refused' ? this.session.state.refusal.robotPlanAssembly : this.preview?.robotPlanAssembly;
  }
  get refusalDetails() {
    return this.session.state.kind === 'refused'
      ? { code: this.session.state.refusal.code, message: this.session.state.refusal.message } : undefined;
  }
  get stateTitle(): string {
    const state = this.session.state;
    switch (state.kind) {
      case 'empty': return 'Aucune analyse';
      case 'loading': return 'Analyse en cours';
      case 'assembled': return 'Preview assemblée';
      case 'expired': return 'Preview expirée';
      case 'error': return state.problem.title;
      case 'refused': return state.refusal.analysis.understandingStatus === 'INCOMPLETE' ? 'Compréhension incomplète'
        : state.refusal.analysis.understandingStatus === 'INVALID' ? 'Compréhension à corriger'
        : 'Compréhension disponible — assemblage incomplet';
    }
  }
  @HostListener('window:focus') @HostListener('document:visibilitychange')
  refreshExpiration(): void { this.session.refreshExpiration(); }

  ngDoCheck(): void {
    const currentAnalysis = this.analysis;
    const currentAssembly = this.assembly;
    if (currentAnalysis && currentAssembly
      && (currentAnalysis !== this.lastAnalysis || currentAssembly !== this.lastAssembly)) {
      this.lastAnalysis = currentAnalysis;
      this.lastAssembly = currentAssembly;
      this.previewParentOpen = true;
    }
  }

  ngAfterViewChecked(): void {
    const current = this.session.state;
    // Focus follows an explicit request's outcome; expiry while reading does not steal it.
    if (this.focusOutcome && current.kind !== 'loading') {
      this.focusOutcome = false;
      if (current.kind !== 'empty') this.feedback.nativeElement.focus({ preventScroll: true });
    }
  }
  ngOnDestroy(): void { this.subscriptions.unsubscribe(); this.session.dispose(); }
}
