import { SecurityActionDirective } from '../../shared/ui/security-action.directive';
import { CommonModule } from '@angular/common';
import { Component, ElementRef, EventEmitter, Input, OnChanges, OnDestroy, Output, ViewChild, inject } from '@angular/core';
import { Subject, takeUntil } from 'rxjs';
import { DeletionKey, DeletionOptions, DeletionService, deletionFailure } from '../../shared/ui/deletion.service';
import { UiNotificationService } from '../../shared/ui/ui-notification.service';

@Component({
  selector: 'app-scenario-archive-action', standalone: true, imports: [SecurityActionDirective, CommonModule],
  template: `
    <button type="button" class="ghost-button" aria-label="Archiver ce scénario" title="Archiver ce scénario"
      [disabled]="busy" (click)="open()" eduPilotAction="SCENARIO_ARCHIVE" [securityProject]="target.projectId">
      <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M3 3h18v4H3zM5 7v14h14V7M10 11h4"/></svg>
    </button>
    <dialog #dialog (cancel)="cancel($event)" aria-label="Archiver le scénario">
      <h2>Archiver le scénario</h2><p><strong>{{name}}</strong></p>
      <p>Le scénario sera retiré du travail actif. Ses versions, preuves et rapports resteront consultables. Aucune nouvelle version, validation, préparation, publication ou exécution ne sera admise.</p>
      <p *ngIf="error" role="alert">{{error}}</p>
      <div class="actions"><button class="secondary-button" type="button" [disabled]="busy" (click)="close()">Annuler</button>
      <button class="primary-button" type="button" [disabled]="busy || !verified" (click)="confirm()" eduPilotAction="SCENARIO_ARCHIVE" [securityProject]="target.projectId">Archiver le scénario</button></div>
    </dialog>`,
  styles: [`:host{display:inline-flex}.ghost-button{min-width:38px;min-height:38px}dialog{max-width:min(520px,calc(100vw - 32px));border:1px solid var(--color-border-separator);border-radius:14px;padding:24px;color:var(--color-text-primary);background:var(--color-surface)}dialog::backdrop{background:#0006}p{line-height:1.6}.actions{display:flex;gap:12px;justify-content:flex-end;flex-wrap:wrap}button:focus-visible{outline:var(--ui-focus);outline-offset:3px}`]
})
export class ScenarioArchiveActionComponent implements OnChanges, OnDestroy {
  @Input({required:true}) target!: DeletionKey;
  @Input({required:true}) name!: string;
  @Output() archived = new EventEmitter<void>();
  @Output() checked = new EventEmitter<DeletionOptions>();
  @ViewChild('dialog') dialog!: ElementRef<HTMLDialogElement>;
  private readonly api = inject(DeletionService);
  private readonly notices = inject(UiNotificationService);
  private readonly cancel$ = new Subject<void>();
  private signature = '';
  busy = false; verified = false; error = '';
  ngOnChanges(): void {
    const signature = JSON.stringify(this.target);
    if (signature !== this.signature) { this.signature = signature; this.cancel$.next(); this.dialog?.nativeElement.close(); this.busy = false; this.verified = false; }
  }
  open(): void {
    if (this.busy) return;
    this.busy = true; this.error = ''; this.verified = false;
    this.api.eligibility(this.target).pipe(takeUntil(this.cancel$)).subscribe({next: options => {
      this.busy = false; this.checked.emit(options);
      if (!options.archivable) { this.notices.show('error', 'Archivage indisponible : les conditions ont changé.'); return; }
      this.verified = true; this.dialog.nativeElement.showModal();
    }, error: cause => { this.busy = false; this.notices.show('error', deletionFailure(cause).replace('Suppression impossible', 'Archivage impossible').replace('conditions de suppression', 'conditions d’archivage')); }});
  }
  confirm(): void {
    if (this.busy || !this.verified) return;
    this.busy = true;
    this.api.archive(this.target).pipe(takeUntil(this.cancel$)).subscribe({next: () => {
      this.busy = false; this.close(); this.notices.show('success', 'Scénario archivé avec succès.'); this.archived.emit();
    }, error: cause => { this.busy = false; this.verified = false; this.error = cause.error?.message || 'Archivage refusé par le serveur. Rechargez les conditions du scénario.'; this.notices.show('error', this.error); }});
  }
  cancel(event: Event): void { if (this.busy) event.preventDefault(); }
  close(): void { if (!this.busy) { this.dialog.nativeElement.close(); this.verified = false; } }
  ngOnDestroy(): void { this.cancel$.next(); this.cancel$.complete(); }
}
