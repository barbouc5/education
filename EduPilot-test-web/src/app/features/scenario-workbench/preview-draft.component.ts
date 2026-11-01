import { SecurityActionDirective } from '../../shared/ui/security-action.directive';
import { Component, EventEmitter, Input, OnChanges, OnDestroy, Output, SimpleChanges, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { CoherentRobotPlanPreviewReceipt, DraftFromPreviewReceipt } from '../../core/models/robot-scenario-workflow.models';
import { RobotPlanPreviewApiService } from '../../core/services/robot-plan-preview-api.service';
import { TestProjectService } from '../../core/services/test-project.service';
import { DraftCreationSession } from './draft-creation.state';

@Component({
  selector: 'app-preview-draft', standalone: true, imports: [SecurityActionDirective, FormsModule, RouterLink],
  template: `
    @if (session; as draft) {
      <section class="glass-panel draft-panel" aria-labelledby="draft-title">
        <h3 id="draft-title">Créer un scénario DRAFT</h3>
        <p>La création enregistre un brouillon. Elle ne vaut pas validation métier et ne prépare, ne publie ni n’exécute de source Robot.</p>
        @if (draft.state.kind !== 'success') {
          <form (ngSubmit)="submit()" [attr.aria-busy]="draft.state.kind === 'pending'">
            <label for="draft-name">Nom métier</label>
            <input id="draft-name" name="businessName" required maxlength="160" [(ngModel)]="draft.name" [disabled]="draft.frozen" aria-describedby="draft-help">
            <label for="draft-description">Description du scénario</label>
            <textarea id="draft-description" name="businessDescription" required maxlength="4000" rows="4" [(ngModel)]="draft.description" [disabled]="draft.frozen" aria-describedby="draft-help"></textarea>
            <p id="draft-help">Nom : 1 à 160 caractères. Description : 1 à 4 000 caractères. Les champs ne peuvent pas être uniquement des espaces.</p>
            @if (!draft.frozen && draft.eligible) {
              <button type="submit" class="primary-button" [disabled]="!draft.canCreate" eduPilotAction="SCENARIO_CREATE" [securityProject]="projectId">Créer le brouillon</button>
            }
            @if (!draft.frozen && !draft.eligible) { <p>Cette preview a expiré. La création d’un brouillon est indisponible.</p> }
            @if (draft.state.kind === 'pending') { <p role="status">Création en cours… Aucune nouvelle demande ne sera envoyée automatiquement.</p> }
            @if (draft.state.kind === 'error' || draft.state.kind === 'ambiguous') {
              <div role="alert"><p>{{ draft.state.message }}</p>
                @if (draft.state.code) { <p>{{ draft.state.code }} (HTTP {{ draft.state.status }})</p> }
              </div>
              @if (draft.canRepeat) { <button type="submit" class="secondary-button" eduPilotAction="SCENARIO_CREATE" [securityProject]="projectId">Renvoyer exactement la même demande</button> }
            }
            @if (draft.frozen) { <p>Les métadonnées sont figées pour préserver la répétition idempotente.</p> }
            @if (draft.state.kind === 'ambiguous') {
              <p>Une répétition identique peut récupérer le reçu, y compris après expiration si la création a déjà abouti.
                Si vous quittez cette page, recherchez le scénario dans la bibliothèque avant de créer un autre brouillon.</p>
            }
          </form>
        } @else {
          <div role="status"><p>Reçu serveur obtenu : scénario et version V{{ draft.state.receipt.versionNumber }} enregistrés.
            Statut retourné : {{ draft.state.receipt.publicationStatus }}.</p></div>
          <a class="secondary-button version-link" [routerLink]="['/scenario-library', draft.state.receipt.scenarioId, 'versions', draft.state.receipt.versionId]"
            [queryParams]="{projectId: projectId}">Consulter la version</a>
        }
      </section>
    }
  `,
  styles: [`
    .draft-panel { padding: 22px; } h3 { margin-top: 0; }
    label { display: block; font-weight: 600; margin: 14px 0 8px; }
    input, textarea { display: block; width: 100%; padding: 10px; border: 1px solid var(--color-border-separator); border-radius: 8px; font: inherit; }
    textarea { resize: vertical; } button { margin: 8px 0; } button:disabled { opacity: .55; cursor: not-allowed; }
    input:focus-visible, textarea:focus-visible, a:focus-visible { outline: 2px solid var(--color-accent-indigo); outline-offset: 3px; }
    button:focus-visible { outline: 2px solid #111; outline-offset: 3px; }
    [role=alert] { color: var(--color-status-danger-text); }
    .version-link { display: inline-flex; align-items: center; text-decoration: none; }
  `]
})
export class PreviewDraftComponent implements OnChanges, OnDestroy {
  @Input({ required: true }) projectId!: string;
  @Input({ required: true }) preview!: CoherentRobotPlanPreviewReceipt;
  @Input() expired = false;
  @Output() draftCreated = new EventEmitter<DraftFromPreviewReceipt>();
  private readonly api = inject(RobotPlanPreviewApiService);
  private readonly projects = inject(TestProjectService);
  session?: DraftCreationSession;
  ngOnChanges(changes: SimpleChanges): void {
    if (!this.session || changes['projectId'] || changes['preview']) {
      this.session?.dispose(); this.session = new DraftCreationSession(this.api, this.projectId, this.preview,
        undefined, receipt => this.draftCreated.emit(receipt));
    }
    this.session.locallyExpired = this.expired;
  }
  submit(): void { this.session?.submit(); }
  ngOnDestroy(): void { this.session?.dispose(); }
}
