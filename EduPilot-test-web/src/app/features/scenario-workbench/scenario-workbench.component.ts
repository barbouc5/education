import { SecurityActionDirective } from '../../shared/ui/security-action.directive';
import { FrenchDatePipe } from '../../shared/ui/french-date.pipe';
import { CommonModule } from '@angular/common';
import { AfterViewChecked, Component, DoCheck, ElementRef, EventEmitter, HostListener, Input, OnDestroy, OnInit, Output, ViewChild, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Subscription, timer } from 'rxjs';
import { ProjectContextService } from '../../core/services/project-context.service';
import { RobotPlanPreviewApiService } from '../../core/services/robot-plan-preview-api.service';
import { TestProjectService } from '../../core/services/test-project.service';
import { PageHeaderComponent } from '../../shared/ui/page-header.component';
import { PreviewAnalysisComponent } from './preview-analysis.component';
import { ScenarioWorkbenchSession } from './scenario-workbench.state';
import { PreviewDraftComponent } from './preview-draft.component';
import { DraftFromPreviewReceipt, RobotPlanPreviewAnalysis } from '../../core/models/robot-scenario-workflow.models';
import { RobotPlanAssemblyResult } from '../../core/models/robot-specification.models';

@Component({
  selector: 'app-scenario-workbench',
  standalone: true,
  imports: [SecurityActionDirective, CommonModule, FrenchDatePipe, FormsModule, RouterLink, PageHeaderComponent, PreviewAnalysisComponent, PreviewDraftComponent],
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
        [disabled]="!session.canGenerate" [attr.aria-busy]="session.state.kind === 'loading'" [attr.aria-describedby]="session.state.kind === 'loading' ? 'workbench-loading' : 'workbench-scope-note'" eduPilotAction="SCENARIO_CREATE" [securityProject]="session.project?.id">
        {{ session.state.kind === 'loading' ? 'Analyse en cours…' : 'Demander une preview IA' }}
      </button>
      <p class="muted scope-note" id="workbench-scope-note">Cette étape prépare une preview. Elle ne crée pas de DRAFT et ne publie ni n’exécute de scénario.</p>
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
            @if (preview; as receipt) {
              @if (session.project; as project) {
                <details class="workflow-disclosure draft-disclosure" [open]="draftSectionOpen" (toggle)="onDraftSectionToggle($event)">
                  <summary aria-controls="preview-draft-content" [attr.aria-expanded]="draftSectionOpen"
                    [attr.aria-disabled]="!previewParentOpen" [attr.tabindex]="previewParentOpen ? 0 : -1"
                    [attr.aria-describedby]="previewParentOpen ? null : 'preview-parent-closed-hint'"
                    [class.temporarily-disabled]="!previewParentOpen" (click)="guardDraftToggle($event)">
                    <span class="disclosure-title">Créer un scénario DRAFT</span>
                    <span class="disclosure-summary">{{ draftSectionSummary }}</span>
                    <span class="disclosure-status" [attr.data-tone]="draftSectionTone">{{ draftSectionStatus }}</span>
                    @if (!previewParentOpen) { <span class="locked-section-indicator" aria-hidden="true"><svg viewBox="0 0 20 20"><path d="M5.5 8V6a4.5 4.5 0 0 1 9 0v2M4 8h12v10H4z" /></svg></span> }
                  </summary>
                  <div class="disclosure-content" id="preview-draft-content" [hidden]="!previewParentOpen || !draftSectionOpen">
                    <app-preview-draft [projectId]="project.id" [preview]="receipt" [expired]="session.state.kind === 'expired'"
                      (draftCreated)="onDraftCreated($event)" />
                  </div>
                </details>
              }
            } @else {
              <details class="workflow-disclosure draft-disclosure" [open]="draftSectionOpen" (toggle)="onDraftSectionToggle($event)">
                <summary aria-controls="preview-draft-unavailable-content" [attr.aria-expanded]="draftSectionOpen"
                  [attr.aria-disabled]="!previewParentOpen" [attr.tabindex]="previewParentOpen ? 0 : -1"
                  [attr.aria-describedby]="previewParentOpen ? null : 'preview-parent-closed-hint'"
                  [class.temporarily-disabled]="!previewParentOpen" (click)="guardDraftToggle($event)">
                  <span class="disclosure-title">Créer un scénario DRAFT</span>
                  <span class="disclosure-summary">{{ refusalDetails?.message || 'Une preview assemblée est requise.' }}</span>
                  <span class="disclosure-status" data-tone="danger">INDISPONIBLE</span>
                  @if (!previewParentOpen) { <span class="locked-section-indicator" aria-hidden="true"><svg viewBox="0 0 20 20"><path d="M5.5 8V6a4.5 4.5 0 0 1 9 0v2M4 8h12v10H4z" /></svg></span> }
                </summary>
                <div class="disclosure-content" id="preview-draft-unavailable-content" [hidden]="!previewParentOpen || !draftSectionOpen">
                  <p>Le serveur n’a pas fourni de preview consommable. Aucun brouillon ne peut être créé à partir de ce résultat.</p>
                  @if (refusalDetails) { <p role="alert"><strong>{{ refusalDetails.code }}</strong> — {{ refusalDetails.message }}</p> }
                </div>
              </details>
            }
            <aside class="scope-note glass-panel">L’assemblage ne vaut ni validation métier, ni permission de publication ou d’exécution.</aside>
          </div>
        </section>
      }
    }
    <span id="preview-parent-closed-hint" class="visually-hidden">Ouvrez la carte « Preview assemblée » pour accéder aux sections.</span>
  `,
  styles: [`
    :host { display: grid; gap: 18px; }
    .creation-form-content { display: grid; gap: 12px; }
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
    .editor { display: grid; gap: 8px; }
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
    .preview-assembly-content { display: grid; gap: 13px; margin-top: 18px; }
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
  readonly session = new ScenarioWorkbenchSession(inject(RobotPlanPreviewApiService));
  private readonly context = inject(ProjectContextService);
  private readonly projects = inject(TestProjectService);
  private readonly subscriptions = new Subscription();
  private focusOutcome = false;
  @ViewChild('feedback', { static: true }) feedback!: ElementRef<HTMLElement>;
  @ViewChild(PreviewDraftComponent) private draftComponent?: PreviewDraftComponent;
  draftSectionOpen = true;
  previewParentOpen = true;
  private lastAnalysis?: RobotPlanPreviewAnalysis;
  private lastAssembly?: RobotPlanAssemblyResult;

  ngOnInit(): void {
    this.subscriptions.add(this.context.project$.subscribe(project => this.session.setProject(project)));
    this.subscriptions.add(timer(1000, 1000).subscribe(() => this.session.refreshExpiration()));
  }
  generate(): void {
    if (!this.session.canGenerate) return;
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
  get draftSectionStatus(): string {
    const state = this.draftComponent?.session?.state;
    if (!state) return this.session.state.kind === 'expired' ? 'EXPIRÉE' : 'À compléter';
    if (state.kind === 'pending') return 'EN COURS';
    if (state.kind === 'success') return state.receipt.publicationStatus;
    if (state.kind === 'error' || state.kind === 'ambiguous') return state.code ?? 'ERREUR';
    return 'À compléter';
  }
  get draftSectionTone(): string {
    const state = this.draftComponent?.session?.state;
    if (state?.kind === 'success') return 'success';
    if (state?.kind === 'error' || state?.kind === 'ambiguous' || this.session.state.kind === 'expired') return 'danger';
    if (state?.kind === 'pending') return 'warning';
    return '';
  }
  get draftSectionSummary(): string {
    const state = this.draftComponent?.session?.state;
    if (state?.kind === 'success') return `Scénario ${state.receipt.scenarioId} · version V${state.receipt.versionNumber} reçue du serveur`;
    if (state?.kind === 'error' || state?.kind === 'ambiguous') return state.message;
    if (state?.kind === 'pending') return 'Demande explicite en cours';
    return this.session.state.kind === 'expired' ? 'La preview a expiré' : 'Nom métier et description requis';
  }
  onDraftSectionToggle(event: Event): void { this.draftSectionOpen = (event.currentTarget as HTMLDetailsElement).open; }
  guardDraftToggle(event: Event): void {
    if (!this.previewParentOpen) event.preventDefault();
  }
  onDraftCreated(receipt: DraftFromPreviewReceipt): void { this.draftCreated.emit(receipt); }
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
        : 'Analyse refusée — mapping indisponible';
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
      this.draftSectionOpen = true;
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
