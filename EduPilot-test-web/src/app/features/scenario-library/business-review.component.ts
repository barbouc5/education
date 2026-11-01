import { SecurityActionDirective } from '../../shared/ui/security-action.directive';
import { UiMessageComponent } from '../../shared/ui/ui-message.component';
import { FrenchDatePipe } from '../../shared/ui/french-date.pipe';
import { CommonModule } from '@angular/common';
import { Component, Input, OnChanges, OnDestroy, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { PersistedRobotScenario, PersistedRobotScenarioVersion } from '../../core/models/persisted-robot-scenario.models';
import { RobotScenarioWorkflowApiService } from '../../core/services/robot-scenario-workflow-api.service';
import { TestProjectService } from '../../core/services/test-project.service';
import { BusinessReviewSession } from './business-review.state';
import { ScenarioVersionMutationGate } from './scenario-version-mutation-gate';

@Component({
  selector: 'app-business-review', standalone: true, imports: [SecurityActionDirective, CommonModule, UiMessageComponent, FrenchDatePipe, FormsModule],
  template: `
    @if (session; as s) {
      <section class="glass-panel review" aria-labelledby="business-review-title" [attr.aria-busy]="s.busy">
        <h3 id="business-review-title">Revue et validation métier</h3>
        <p>La validation métier n’est pas une certification technique V4. La préparation de source est une action séparée ; elle ne publie pas la version.</p>
        <p>La lecture du contenu recherche aussi les validations métier enregistrées sur le serveur. Seule une approbation correspondant à l’empreinte courante peut être réutilisée, sans nouvelle validation.</p>
        <button type="button" class="secondary-button" [class.is-loading]="s.loading || s.validationLoading" (click)="s.load()" [disabled]="s.busy">{{ s.review ? 'Relire le contenu et les validations enregistrées' : 'Charger le contenu à valider' }}</button>
        @if (s.validationState === 'ambiguous' || s.preparationState === 'ambiguous') {
          <p>Une opération peut déjà être enregistrée. Vous pouvez renvoyer la même demande ou relire le contenu et les audits serveur avant de poursuivre.</p>
        }
        @if (s.loading) { <p role="status">Chargement du contenu serveur…</p> }
        @if (s.validationLoading) { <p role="status">Recherche des validations métier enregistrées…</p> }
        @if (s.validationMessage) { <p role="status" class="validation-lookup-message">{{ s.validationMessage }}</p> }
        @if (s.message) { <app-ui-message tone="danger">{{ s.message }}</app-ui-message> }
        @if (s.review; as review) {
          <h4>Contenu présenté pour approbation</h4>
          <p>{{ review.businessName }}</p><p class="preserve">{{ review.businessDescription }}</p>
          <p>Empreinte du contenu : <code class="content-hash">{{ review.contentHash }}</code></p>
          @if (review.provenance; as evidence) {
          <h4>Compréhension métier persistée</h4>
          <p>Intention : {{ evidence.understanding.intent ?? 'Non renseignée' }}</p>
          <ol class="business-steps">@for (step of evidence.understanding.steps; track $index) {
            <li>{{ step.action ?? 'Action non renseignée' }}
              <p>Données : {{ step.data.join(', ') || 'Aucune fournie' }}</p><p>Assertion : {{ step.assertion ?? 'Non renseignée' }}</p>
            </li>
          }</ol>
          @for (group of understandingGroups; track group.label) {
            <h5>{{ group.label }}</h5>
            @if (group.items.length) { <ul>@for (item of group.items; track $index) { <li>{{ item }}</li> }</ul> }
            @else { <p>Aucun élément fourni.</p> }
          }
          } @if (review.deterministicProvenance; as evidence) {
            <h4>Conception déterministe persistée</h4>
            <p>{{ evidence.scenarioName }} · Preuve de conception, schéma {{ evidence.schemaVersion }}.</p>
            <ol>@for (step of evidence.structuredSteps; track $index) { <li>{{ step.capability }}<pre>{{ step.parameters | json }}</pre></li> }</ol>
            @if (evidence.schemaVersion === 3) {
              <p>Associations humaines au catalogue V4. La compilation signée ne remplace pas votre validation métier. La certification physique reste contrôlée par le serveur.</p>
            } @else { <p>La validation métier ne requiert pas de certification physique pour une preuve logique de schéma 2.</p> }
          }
          <h4>RobotPlan de cette revue</h4><p>{{ review.plan.name }}</p>
          <ol class="review-plan">@for (step of review.plan.steps; track $index) { <li><code>{{ step.keyword }}</code> — {{ step.arguments.join(', ') || 'Sans argument' }}</li> }</ol>
          <details><summary>Plan JSON exact retourné</summary><pre>{{ review.plan | json }}</pre></details>
          <h4>Provenance fournie par le serveur</h4>
          @if (review.provenance; as evidence) {
          <p>Preview d’origine : {{ evidence.id }} · Création : {{ evidence.createdAt | frenchDate }}.</p>
          <p>La date d’expiration de cette preview consommée ne détermine pas la validité actuelle de la version.</p>
          <p>Catalogue : {{ evidence.catalogHash }} · Certification enregistrée : {{ evidence.certificationHash }}.</p>
          <p>Ces empreintes d’archive ne prouvent pas une certification V4 actuelle.</p>
          <details><summary>Preuve persistée retournée, traces et diagnostics disponibles</summary><pre>{{ evidence | json }}</pre></details>
          <p>Les diagnostics de mapping absents de la preuve ne sont pas reconstruits. Aucune nouvelle analyse IA n’est effectuée.</p>
          } @if (review.deterministicProvenance; as evidence) {
            <p>Preview d’origine : {{ evidence.id }} · Empreinte catalogue : {{ evidence.catalogHash }}.</p>
            <p>Cette preuve de conception ne constitue pas une certification physique V4 courante.</p>
            <details><summary>Preuve de conception persistée</summary><pre>{{ evidence | json }}</pre></details>
          }
          @if (s.validationState === 'idle' && s.validationLookupDone) {
            <label class="confirmation"><input type="checkbox" name="businessConfirmation" [(ngModel)]="s.confirmed" [disabled]="s.busy">
              Je confirme avoir vérifié le contenu métier et le RobotPlan ci-dessus pour l’empreinte affichée.</label>
            <button type="button" class="primary-button validate-business" (click)="validate()" [disabled]="!s.canValidate" eduPilotAction="SCENARIO_VALIDATE" [securityProject]="scenario.projectId">Valider explicitement le contenu métier</button>
          }
          @if (s.validationState === 'pending') { <p role="status">Validation en cours…</p> }
          @if (s.validationState === 'ambiguous') { <button type="button" class="secondary-button repeat-validation" (click)="repeatValidation()" [disabled]="s.busy" eduPilotAction="SCENARIO_VALIDATE" [securityProject]="scenario.projectId">Renvoyer la même validation</button> }
          @if (s.validation; as validation) {
            <div role="status" class="validation-receipt"><p>{{ s.validationReused ? 'Validation métier déjà enregistrée et réutilisable' : 'Validation métier confirmée par reçu serveur' }} : {{ validation.id }}.</p>
              <p>{{ validation.validatedAt | frenchDate }} · Acteur : {{ validation.actor.id }} ({{ validation.actor.origin }}) · Contenu : {{ validation.contentHash }}</p></div>
            <h4>Préparation de source Robot</h4>
            <p>La source sera générée uniquement côté serveur, après ses contrôles de permission et de certification V4.</p>
            @if (s.preparationState === 'idle') { <button type="button" class="primary-button prepare-source" (click)="prepare()" [disabled]="!s.canPrepare" eduPilotAction="SCENARIO_PREPARE" [securityProject]="scenario.projectId">Préparer la source Robot</button> }
          }
          @if (s.preparationState === 'pending') { <p role="status">Préparation en cours…</p> }
          @if (s.preparationState === 'ambiguous') { <button type="button" class="secondary-button repeat-preparation" (click)="repeatPreparation()" [disabled]="s.busy" eduPilotAction="SCENARIO_PREPARE" [securityProject]="scenario.projectId">Renvoyer la même préparation</button> }
          @if (s.preparation; as preparation) {
            <div role="status" class="preparation-receipt"><p>Préparation confirmée par reçu serveur. La préparation ne vaut pas publication.</p>
              <p>SHA-256 : {{ preparation.sourceSha256 }} · {{ preparation.sourceBytes }} octets · Générateur : {{ preparation.generatorVersion }}</p>
              <p>Préparée le {{ preparation.preparedAt | frenchDate }} · Validation : {{ preparation.validationId }}</p></div>
            <button type="button" class="secondary-button read-source" (click)="s.readSource()" [disabled]="s.busy">Lire la source enregistrée</button>
          }
          @if (s.sourceLoading) { <p role="status">Lecture de la source…</p> }
          @if (s.sourceMessage) { <app-ui-message tone="danger">{{ s.sourceMessage }}</app-ui-message> }
          @if (s.sourceVersion; as source) { <h4>Source enregistrée — {{ source.publicationStatus }}</h4><pre class="prepared-source">{{ source.robotSource }}</pre> }
        }
      </section>
    }
  `,
  styles: [`:host{display:block}.review{padding:22px}button{margin:8px 10px 8px 0}.confirmation{display:block;margin:18px 0}.confirmation input{margin-right:8px}pre{white-space:pre-wrap;overflow:auto;max-height:420px;padding:14px;background:var(--color-bg-app)}p,li,code{overflow-wrap:anywhere}.preserve{white-space:pre-wrap}.error{color:var(--color-status-danger-text)}button:focus-visible,summary:focus-visible{outline:2px solid #111;outline-offset:3px}input:focus-visible{outline:2px solid var(--color-accent-indigo);outline-offset:3px}`]
})
export class BusinessReviewComponent implements OnChanges, OnDestroy {
  @Input({ required: true }) scenario!: PersistedRobotScenario;
  @Input({ required: true }) version!: PersistedRobotScenarioVersion;
  private readonly api = inject(RobotScenarioWorkflowApiService);
  private readonly projects = inject(TestProjectService);
  private readonly gate = inject(ScenarioVersionMutationGate, { optional: true }) ?? new ScenarioVersionMutationGate();
  session?: BusinessReviewSession;
  ngOnChanges(): void { this.session?.dispose(); this.session = new BusinessReviewSession(this.api, this.scenario, this.version, undefined, this.gate); }
  get understandingGroups() {
    const u = this.session?.review?.provenance?.understanding;
    return u ? [{ label: 'Préconditions', items: u.preconditions }, { label: 'Données de test', items: u.testData },
      { label: 'Assertions globales', items: u.assertions }, { label: 'Ambiguïtés', items: u.ambiguities },
      { label: 'Questions', items: u.clarificationQuestions }, { label: 'Hypothèses', items: u.assumptions }, { label: 'Informations manquantes', items: u.missingInformation }] : [];
  }
  validate(): void { this.session?.validate(); }
  repeatValidation(): void { this.session?.repeatValidation(); }
  prepare(): void { this.session?.prepare(); }
  repeatPreparation(): void { this.session?.repeatPreparation(); }
  ngOnDestroy(): void { this.session?.dispose(); }
}
