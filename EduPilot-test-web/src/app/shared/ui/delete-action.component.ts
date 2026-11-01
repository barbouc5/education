import { SecurityActionDirective } from './security-action.directive';
import { CommonModule } from '@angular/common';
import { Component, ElementRef, EventEmitter, Injector, Input, OnChanges, OnDestroy, Output, ViewChild, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Subject, finalize, takeUntil } from 'rxjs';
import { DeletionKey, DeletionOptions, DeletionService, projectDeletionFailure, deletionFailure } from './deletion.service';
import { UiNotificationService } from './ui-notification.service';

@Component({
  selector: 'app-delete-action', standalone: true, imports: [SecurityActionDirective, CommonModule, FormsModule],
  template: `
    <button *ngIf="showTrigger" type="button" class="ghost-button" [eduPilotAction]="target.type === 'PROJECT' ? 'PROJECT_MANAGE' : (target.type === 'SCENARIO' || target.type === 'VERSION' ? 'SCENARIO_DELETE' : 'CATALOG_MANAGE')" [securityProject]="target.projectId" (click)="openDialog()" [disabled]="busy">{{label}}</button>
    <dialog #dialog (cancel)="cancel($event)" aria-label="Confirmation de suppression définitive">
      <h3>Suppression définitive</h3>
      <p *ngIf="!options && displayName"><strong>{{displayName}}</strong> · {{typeLabel}}</p>
      <p *ngIf="loading" role="status">Vérification des dépendances…</p>
      <ng-container *ngIf="options as data">
        <p><strong>{{data.name}}</strong> · {{typeLabel}}</p>
        <p>Cette opération est irréversible. Seules les données non protégées identifiées par le serveur seront supprimées. Les fichiers Robot et rapports ne sont jamais effacés.</p>
        <ul *ngIf="data.blockers.length" aria-label="Dépendances bloquantes"><li *ngFor="let blocker of data.blockers">{{blocker}}</li></ul>
        <label *ngIf="data.allowed">Saisissez le nom exact « {{data.name}} »
          <input [(ngModel)]="confirmation" [disabled]="busy" autocomplete="off">
        </label>
      </ng-container>
      <p *ngIf="error" role="alert">{{error}}</p>
      <div class="ui-toolbar">
        <button type="button" class="secondary-button" autofocus [disabled]="busy" (click)="close()">Annuler</button>
        <button type="button" class="secondary-button" *ngIf="error && !loading" [disabled]="busy" (click)="refresh()">Recharger les dépendances</button>
        <button type="button" class="primary-button" *ngIf="options?.allowed" [disabled]="busy || loading || confirmation !== options?.name" [eduPilotAction]="target.type === 'PROJECT' ? 'PROJECT_MANAGE' : (target.type === 'SCENARIO' || target.type === 'VERSION' ? 'SCENARIO_DELETE' : 'CATALOG_MANAGE')" [securityProject]="target.projectId" (click)="submit()">Supprimer définitivement</button>
      </div>
    </dialog>
  `,
  styles: [`
    :host{display:inline-block}dialog{max-width:min(560px,calc(100vw - 32px));max-height:80dvh;overflow:auto;padding:24px;border:1px solid var(--color-border-separator);border-radius:16px;color:var(--color-text-primary);background:var(--color-surface)}
    dialog::backdrop{background:rgb(0 0 0 / .35)}h3{margin-top:0}label{display:grid;gap:8px;margin:16px 0}input{width:100%;min-height:40px}button:focus-visible,input:focus-visible{outline:var(--ui-focus);outline-offset:3px}[role=alert]{color:var(--color-status-danger-text)}
  `]
})
export class DeleteActionComponent implements OnChanges, OnDestroy {
  @Input({ required: true }) target!: DeletionKey;
  @Input() label = 'Supprimer';
  @Input() showTrigger = true;
  @Input() displayName = '';
  // Existing Projects mode preserves its endpoint; other icons use protected eligibility.
  @Input() projectMode = false;
  @Input() eligibilityMode = false;
  @Output() checked = new EventEmitter<DeletionOptions>();
  @Output() checkFailed = new EventEmitter<unknown>();
  @Output() deleted = new EventEmitter<void>();
  @ViewChild('dialog') private dialog?: ElementRef<HTMLDialogElement>;
  private readonly injector = inject(Injector);
  private readonly notifications = inject(UiNotificationService);
  private readonly cancelled$ = new Subject<void>();
  private readonly destroyed$ = new Subject<void>();
  private trigger?: HTMLElement;
  options?: DeletionOptions;
  confirmation = '';
  loading = false;
  busy = false;
  error = '';
  get typeLabel(): string { return { PROJECT: 'Projet', SCENARIO: 'Scénario', VERSION: 'Version', KEYWORD: 'Mot-clé', ARGUMENT: 'Argument', CATALOG: 'Configuration Robot' }[this.target.type]; }
  ngOnChanges(): void { this.cancelled$.next(); this.close(); this.options = undefined; }
  openDialog(): void {
    this.trigger = document.activeElement as HTMLElement;
    const dialog = this.dialog?.nativeElement;
    if (dialog?.showModal) dialog.showModal(); else dialog?.setAttribute('open', '');
    this.refresh();
  }
  openVerified(options: DeletionOptions): void {
    if (this.busy) return;
    this.cancelled$.next(); this.options = options; this.confirmation = ''; this.error = ''; this.loading = false;
    this.trigger = document.activeElement as HTMLElement;
    const dialog = this.dialog?.nativeElement;
    if (dialog?.showModal) dialog.showModal(); else dialog?.setAttribute('open', '');
  }
  refresh(preserveError = false): void {
    if (this.busy) return;
    this.cancelled$.next(); this.options = undefined; this.confirmation = ''; if (!preserveError) this.error = ''; this.loading = true;
    const api = this.injector.get(DeletionService);
    const request = this.projectMode ? api.projectOptions(this.target.projectId) : this.eligibilityMode ? api.eligibility(this.target) : api.options(this.target);
    request.pipe(takeUntil(this.cancelled$), takeUntil(this.destroyed$),
      finalize(() => this.loading = false)).subscribe({
      next: options => { this.options = options; this.checked.emit(options); },
      error: response => {
        this.error = this.projectMode ? projectDeletionFailure(response) : this.eligibilityMode ? deletionFailure(response) : response.error?.message || 'Les dépendances ne peuvent pas être vérifiées. Aucune suppression effectuée.';
        this.checkFailed.emit(response);
      }
    });
  }
  submit(): void {
    if (this.busy || this.loading || !this.options?.allowed || this.confirmation !== this.options.name) return;
    this.busy = true; this.error = '';
    this.injector.get(DeletionService).delete(this.target, this.options, this.confirmation)
      .pipe(takeUntil(this.cancelled$), takeUntil(this.destroyed$), finalize(() => this.busy = false)).subscribe({
        next: () => {
          const feminine = this.target.type === 'VERSION' || this.target.type === 'CATALOG';
          this.notifications.show('success', this.typeLabel + (feminine ? ' supprimée' : ' supprimé') + ' avec succès.');
          this.busy = false; this.close(); this.deleted.emit();
        },
        error: response => {
          this.error = this.eligibilityMode ? deletionFailure(response) : this.projectMode && (response.status === 401 || response.status === 403)
            ? projectDeletionFailure(response)
            : response.error?.message || 'Le serveur n’a pas confirmé la suppression. Rechargez la liste avant toute nouvelle tentative.';
          if (this.options) this.options = { ...this.options, allowed: false, blockers: Array.isArray(response.error?.dependencies) ? response.error.dependencies : this.options.blockers };
          this.notifications.show('error', this.error);
          if (this.projectMode || this.eligibilityMode) {
            this.checkFailed.emit(response);
            if (response.status === 409) { this.busy = false; this.refresh(true); }
          }
        }
      });
  }
  cancel(event: Event): void { if (this.busy) event.preventDefault(); else this.close(); }
  close(): void {
    if (this.busy) return;
    this.cancelled$.next();
    const dialog = this.dialog?.nativeElement;
    if (dialog?.open) { if (dialog.close) dialog.close(); else dialog.removeAttribute('open'); this.trigger?.focus(); }
  }
  ngOnDestroy(): void { this.destroyed$.next(); this.destroyed$.complete(); this.cancelled$.complete(); }
}
