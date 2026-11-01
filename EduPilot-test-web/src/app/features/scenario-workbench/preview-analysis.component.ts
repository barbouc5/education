import { CommonModule } from '@angular/common';
import { Component, Input, OnChanges, SimpleChanges } from '@angular/core';
import { RobotPlanPreviewAnalysis } from '../../core/models/robot-scenario-workflow.models';
import { AssembledRobotPlan, RobotPlanAssemblyResult } from '../../core/models/robot-specification.models';

type PreviewSection = 'understanding' | 'mapping' | 'diagnostics' | 'assembly';

@Component({
  selector: 'app-preview-analysis',
  standalone: true,
  imports: [CommonModule],
  template: `
    <details class="workflow-disclosure" [open]="opened.understanding" (toggle)="onToggle('understanding', $event)">
      <summary aria-controls="preview-understanding-content" [attr.aria-expanded]="opened.understanding"
        [attr.aria-disabled]="parentCollapsed" [attr.tabindex]="parentCollapsed ? -1 : 0"
        [attr.aria-describedby]="parentCollapsed ? 'preview-parent-closed-hint' : null" [class.temporarily-disabled]="parentCollapsed">
        @if (parentCollapsed) { <span class="locked-section-indicator" aria-hidden="true"><svg viewBox="0 0 20 20"><path d="M5.5 8V6a4.5 4.5 0 0 1 9 0v2M4 8h12v10H4z" /></svg></span> }
        <span class="disclosure-title">Compréhension métier</span>
        <span class="disclosure-summary">{{ analysis.understanding.intent || 'Intention à préciser' }}</span>
        <span class="disclosure-status" [attr.data-tone]="understandingTone">{{ analysis.understandingStatus }}</span>
      </summary>
      <div class="disclosure-content" id="preview-understanding-content" [hidden]="parentCollapsed || !opened.understanding">
        <p class="status">{{ understandingLabel }} <small>({{ analysis.understandingStatus }})</small></p>
        <p class="intent">{{ analysis.understanding.intent || 'Intention à préciser' }}</p>
        <h4>Étapes comprises par l’IA</h4>
        @if (analysis.understanding.steps.length) {
          <ol class="business-steps">
            @for (step of analysis.understanding.steps; track $index) {
              <li><strong>{{ step.action || 'Action à préciser' }}</strong>
                @if (step.data.length) { <p>Données : {{ step.data.join(', ') }}</p> }
                @if (step.assertion) { <p>Résultat attendu : {{ step.assertion }}</p> }
              </li>
            }
          </ol>
        } @else { <p>Aucune étape comprise n’a été retournée.</p> }
        <div class="detail-grid">
          @for (group of understandingGroups; track group.label) {
            <article><h4>{{ group.label }}</h4>
              @if (group.items.length) { <ul>@for (item of group.items; track $index) { <li>{{ item }}</li> }</ul> }
              @else { <p class="muted">Aucun élément signalé.</p> }
            </article>
          }
        </div>
      </div>
    </details>

    <details class="workflow-disclosure" [open]="opened.mapping" (toggle)="onToggle('mapping', $event)">
      <summary aria-controls="preview-mapping-content" [attr.aria-expanded]="opened.mapping"
        [attr.aria-disabled]="parentCollapsed" [attr.tabindex]="parentCollapsed ? -1 : 0"
        [attr.aria-describedby]="parentCollapsed ? 'preview-parent-closed-hint' : null" [class.temporarily-disabled]="parentCollapsed">
        @if (parentCollapsed) { <span class="locked-section-indicator" aria-hidden="true"><svg viewBox="0 0 20 20"><path d="M5.5 8V6a4.5 4.5 0 0 1 9 0v2M4 8h12v10H4z" /></svg></span> }
        <span class="disclosure-title">Mapping et capacités</span>
        <span class="disclosure-summary">{{ mappedCount }} capacité(s) associée(s)</span>
        <span class="disclosure-status" [attr.data-tone]="mappingTone">{{ analysis.mappingStatus }}</span>
      </summary>
      <div class="disclosure-content" id="preview-mapping-content" [hidden]="parentCollapsed || !opened.mapping">
        <p>État du mapping : <strong>{{ analysis.mappingStatus }}</strong> · Diagnostic : <strong>{{ mappingLabel(analysis.mappingDiagnosticStatus) }}</strong></p>
        <p>Catalogue de capacités : V{{ analysis.catalogConfigurationVersion ?? assembly.catalogConfigurationVersion }}</p>
        <p class="muted">Les capacités et Keywords ci-dessous proviennent de la réponse du serveur.</p>
        @if (analysis.mappingDiagnostics.length) {
          <ol class="mapping-diagnostics">
            @for (diagnostic of analysis.mappingDiagnostics; track $index) {
              <li><strong>Étape {{ diagnostic.stepIndex + 1 }}</strong>
                @if (diagnostic.capability; as capability) {
                  <p>Capacité : {{ capabilityLabel(capability.type) }}
                    @if (capability.target) { <span> · Cible : {{ capability.target }}</span> }
                  </p>
                  @if (capability.arguments.length) { <p>Arguments : {{ capability.arguments.join(', ') }}</p> }
                } @else { <p>Capacité : non associée</p> }
                @if (diagnostic.keywordName) { <p>Keyword : <code>{{ diagnostic.keywordName }}</code></p> }
                @if (diagnostic.ruleId) { <p class="muted">Règle de mapping : {{ diagnostic.ruleId }}</p> }
              </li>
            }
          </ol>
        } @else { <p>Aucune capacité par étape n’a été retournée.</p> }
        @if (analysis.mappingRuleIds.length) { <p>Règles utilisées : {{ analysis.mappingRuleIds.join(', ') }}</p> }
      </div>
    </details>

    <details class="workflow-disclosure" [open]="opened.diagnostics" (toggle)="onToggle('diagnostics', $event)">
      <summary aria-controls="preview-diagnostics-content" [attr.aria-expanded]="opened.diagnostics"
        [attr.aria-disabled]="parentCollapsed" [attr.tabindex]="parentCollapsed ? -1 : 0"
        [attr.aria-describedby]="parentCollapsed ? 'preview-parent-closed-hint' : null" [class.temporarily-disabled]="parentCollapsed">
        @if (parentCollapsed) { <span class="locked-section-indicator" aria-hidden="true"><svg viewBox="0 0 20 20"><path d="M5.5 8V6a4.5 4.5 0 0 1 9 0v2M4 8h12v10H4z" /></svg></span> }
        <span class="disclosure-title">Diagnostics et blocages</span>
        <span class="disclosure-summary">{{ diagnosticSummary }}</span>
        <span class="disclosure-status" [attr.data-tone]="diagnosticTone">{{ diagnosticStatus }}</span>
      </summary>
      <div class="disclosure-content" id="preview-diagnostics-content" [hidden]="parentCollapsed || !opened.diagnostics">
        @if (refusal) {
          <div class="server-refusal" role="alert"><strong>{{ refusal.code }}</strong><p>{{ refusal.message }}</p></div>
        }
        @if (analysis.issues.length) {
          <h4>Diagnostics métier</h4>
          <ul class="issues">@for (issue of analysis.issues; track $index) {
            <li><strong>{{ issue.blocking ? 'Blocage' : 'Information' }}</strong> : {{ issue.message }}
              <small>({{ issue.code }}@if (issue.field) { · {{ issue.field }} })</small>
            </li>
          }</ul>
        } @else { <p>Aucun diagnostic métier n’a été retourné.</p> }
        @if (analysis.mappingDiagnostics.length) {
          <h4>Diagnostics de mapping</h4>
          <ul class="mapping-diagnostic-list">@for (diagnostic of analysis.mappingDiagnostics; track $index) {
            <li><strong>Étape {{ diagnostic.stepIndex + 1 }} — {{ mappingLabel(diagnostic.status) }}</strong>
              @if (diagnostic.message) { <span> : {{ diagnostic.message }}</span> }
              @if (diagnostic.keywordName) { <span> · Keyword {{ diagnostic.keywordName }}</span> }
              @if (diagnostic.ruleId) { <span> · Règle {{ diagnostic.ruleId }}</span> }
            </li>
          }</ul>
        }
        @if (assembly.diagnostics.length) {
          <h4>Diagnostics d’assemblage</h4>
          <ul>@for (diagnostic of assembly.diagnostics; track $index) {
            <li><strong>{{ diagnostic.code }}</strong> : {{ diagnostic.message }}
              @if (diagnostic.businessStepIndex !== null) { <span> · Étape métier {{ diagnostic.businessStepIndex + 1 }}</span> }
              @if (diagnostic.assertionReference; as reference) {
                <span> · Assertion {{ reference.scope === 'GLOBAL' ? 'globale' : 'd’étape' }} {{ reference.index + 1 }}</span>
              }
            </li>
          }</ul>
        }
        @if (!refusal && !analysis.issues.length && !analysis.mappingDiagnostics.length && !assembly.diagnostics.length) {
          <p>Aucun diagnostic métier, mapping ou assemblage n’a été retourné.</p>
        }
      </div>
    </details>

    <details class="workflow-disclosure" [open]="opened.assembly" (toggle)="onToggle('assembly', $event)"
      [attr.data-assembly-status]="assembly.status">
      <summary aria-controls="preview-assembly-detail-content" [attr.aria-expanded]="opened.assembly"
        [attr.aria-disabled]="parentCollapsed" [attr.tabindex]="parentCollapsed ? -1 : 0"
        [attr.aria-describedby]="parentCollapsed ? 'preview-parent-closed-hint' : null" [class.temporarily-disabled]="parentCollapsed">
        @if (parentCollapsed) { <span class="locked-section-indicator" aria-hidden="true"><svg viewBox="0 0 20 20"><path d="M5.5 8V6a4.5 4.5 0 0 1 9 0v2M4 8h12v10H4z" /></svg></span> }
        <span class="disclosure-title">Résultat d’assemblage et RobotPlan</span>
        <span class="disclosure-summary">Catalogue V{{ assembly.catalogConfigurationVersion }} · Registre {{ assembly.registryVersion }} · Mapping {{ assembly.mappingRulesetVersion }}</span>
        <span class="disclosure-status" [attr.data-tone]="assemblyTone">{{ assembly.status }}</span>
      </summary>
      <div class="disclosure-content" id="preview-assembly-detail-content" [hidden]="parentCollapsed || !opened.assembly">
        <p>Statut d’assemblage : <strong>{{ assembly.status }}</strong></p>
        <p class="muted">Version catalogue : V{{ assembly.catalogConfigurationVersion }} · Registre : {{ assembly.registryVersion }} · Règles de mapping : {{ assembly.mappingRulesetVersion }}</p>
        @if (assembled; as result) {
          <h4>RobotPlan — {{ result.plan.name }}</h4>
          <ol class="robot-steps">@for (step of result.plan.steps; track $index) {
            <li><code>{{ step.keyword }}</code> — {{ step.arguments.join(', ') || 'Sans argument' }}</li>
          }</ol>
          <details class="json-details"><summary>Consulter le RobotPlan JSON</summary><pre>{{ result.plan | json }}</pre></details>
          <h4>Traces entre étapes métier et Robot</h4>
          <ol class="traces">@for (trace of result.traces; track $index) {
            <li>Étape métier {{ trace.businessStepIndex + 1 }} → étape Robot {{ trace.robotStepIndex + 1 }} :
              <code>{{ trace.keywordName }}</code> · {{ capabilityLabel(trace.capabilityType) }} · règle {{ trace.ruleId }}
              @for (reference of trace.assertionReferences; track $index) {
                <span> · Assertion {{ reference.scope === 'GLOBAL' ? 'globale' : 'd’étape' }} {{ reference.index + 1 }}</span>
              }
            </li>
          }</ol>
        } @else { <p>Le serveur n’a retourné aucun RobotPlan exploitable.</p> }
      </div>
    </details>
  `,
  styles: [`
    :host { display: grid; grid-template-columns: minmax(0, 1fr); min-width: 0; gap: 13px; }
    h4 { margin: 18px 0 8px; } li + li { margin-top: 10px; } li p { margin: 5px 0; }
    .detail-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(240px, 100%), 1fr)); gap: 0 24px; }
    .muted, small { color: var(--color-text-secondary); }
    .intent, .status { font-weight: 600; }
    pre { overflow: auto; max-height: 420px; padding: 14px; background: var(--color-bg-app); border-radius: 8px; }
    code, pre, li, p { overflow-wrap: anywhere; }
    .workflow-disclosure .disclosure-content > h4:first-child { margin-top: 0; }
    .server-refusal { overflow-wrap: anywhere; padding: 12px; border: 1px solid var(--color-status-danger-text); border-radius: 10px; color: var(--color-status-danger-text); background: var(--color-status-danger-bg); }
    .server-refusal p { margin: 6px 0 0; }
    .json-details { margin-top: 14px; border-top: 1px solid #ececec; }
    .json-details > summary { padding: 12px 0; cursor: pointer; }
    .json-details > summary:focus-visible { outline: 2px solid #111; outline-offset: 3px; }
    summary.temporarily-disabled { pointer-events: none; cursor: default; }
    @media (max-width: 600px) {
      .workflow-disclosure > summary { flex-wrap: wrap; }
      .workflow-disclosure .disclosure-status { max-width: 100%; overflow-wrap: anywhere; }
    }
  `]
})
export class PreviewAnalysisComponent implements OnChanges {
  @Input({ required: true }) analysis!: RobotPlanPreviewAnalysis;
  @Input({ required: true }) assembly!: RobotPlanAssemblyResult;
  @Input() refusal?: { code: string; message: string };
  @Input() parentCollapsed = false;

  opened: Record<PreviewSection, boolean> = this.allOpen();

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['analysis'] || changes['assembly']) this.opened = this.allOpen();
  }

  onToggle(section: PreviewSection, event: Event): void {
    const details = event.currentTarget as HTMLDetailsElement;
    if (this.parentCollapsed) {
      // Preserve the child's prior open state while its parent temporarily disables interaction.
      queueMicrotask(() => { details.open = this.opened[section]; });
      return;
    }
    this.opened = { ...this.opened, [section]: details.open };
  }

  get assembled(): AssembledRobotPlan | undefined { return this.assembly.status === 'ASSEMBLED' ? this.assembly : undefined; }
  get understandingLabel(): string {
    return ({ COMPLETE: 'Compréhension complète', INCOMPLETE: 'Compréhension incomplète', INVALID: 'Compréhension à corriger' } as Record<string, string>)[this.analysis.understandingStatus]
      ?? this.analysis.understandingStatus;
  }
  get understandingTone(): string {
    return this.analysis.understandingStatus === 'COMPLETE' ? 'success'
      : this.analysis.understandingStatus === 'INVALID' ? 'danger'
      : this.analysis.understandingStatus === 'INCOMPLETE' ? 'warning' : '';
  }
  get mappedCount(): number { return this.analysis.mappingDiagnostics.filter(item => item.status === 'MAPPED').length; }
  get mappingTone(): string { return this.analysis.mappingStatus === 'MAPPED' ? 'success' : 'warning'; }
  get blockingCount(): number {
    return this.analysis.issues.filter(issue => issue.blocking).length
      + this.analysis.mappingDiagnostics.filter(item => !['MAPPED', 'NOT_EVALUATED'].includes(item.status)).length
      + this.assembly.diagnostics.length;
  }
  get diagnosticStatus(): string { return this.refusal?.code ?? (this.blockingCount ? 'BLOCAGE' : 'OK'); }
  get diagnosticSummary(): string {
    if (this.refusal) return this.refusal.message;
    return this.blockingCount ? `${this.blockingCount} diagnostic(s) bloquant(s)` : 'Aucun blocage signalé';
  }
  get diagnosticTone(): string { return this.refusal || this.blockingCount ? 'danger' : 'success'; }
  get assemblyTone(): string { return this.assembly.status === 'ASSEMBLED' ? 'success' : 'danger'; }
  get understandingGroups(): { label: string; items: string[] }[] {
    const u = this.analysis.understanding;
    return [
      { label: 'Préconditions', items: u.preconditions }, { label: 'Assertions', items: u.assertions },
      { label: 'Données de test', items: u.testData }, { label: 'Ambiguïtés', items: u.ambiguities },
      { label: 'Questions de clarification', items: [...new Set([...u.clarificationQuestions, ...this.analysis.clarificationQuestions])] },
      { label: 'Informations manquantes', items: u.missingInformation }, { label: 'Hypothèses', items: u.assumptions }
    ];
  }
  mappingLabel(status: string): string {
    return ({ MAPPED: 'Associé', CAPABILITY_MISSING: 'Capacité indisponible', AMBIGUOUS: 'Correspondance ambiguë',
      ARGUMENT_INVALID: 'Argument invalide', NOT_EVALUATED: 'Non évalué' } as Record<string, string>)[status] ?? status;
  }
  capabilityLabel(type: string | null): string {
    if (type === null) return 'Association humaine au catalogue V4';
    return ({ NAVIGATION: 'Navigation', PAGE_TITLE_VERIFICATION: 'Vérification du titre', SHELL_VERIFICATION: 'Vérification du shell',
      UNSUPPORTED: 'Capacité non prise en charge' } as Record<string, string>)[type] ?? type;
  }
  private allOpen(): Record<PreviewSection, boolean> {
    return { understanding: true, mapping: true, diagnostics: true, assembly: true };
  }
}
