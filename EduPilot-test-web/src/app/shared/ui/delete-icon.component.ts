import { SecurityActionDirective } from './security-action.directive';
import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, Output, ViewChild, Injector, OnChanges, OnDestroy, inject } from '@angular/core';
import { DeleteActionComponent } from './delete-action.component';
import { DeletionKey, DeletionOptions, deletionFailure } from './deletion.service';
import { Subject, takeUntil } from 'rxjs';
import { DeletionCheckQueue } from './deletion-check-queue.service';

export interface DeletionState {
  status: 'checking' | 'ready' | 'forbidden' | 'unavailable';
  options?: DeletionOptions;
  reason?: string;
}

@Component({
  selector: 'app-delete-icon, app-project-delete-action', standalone: true, imports: [SecurityActionDirective, CommonModule, DeleteActionComponent],
  template: `
    <span class="project-delete-control" (mouseenter)="tooltipOpen = true" (mouseleave)="tooltipOpen = false">
      <button type="button" class="ghost-button trash-action" [class.is-allowed]="allowed"
        [attr.aria-disabled]="!allowed" [attr.aria-busy]="state.status === 'checking'"
        [attr.aria-label]="(allowed ? actionLabel + ' ' : 'Conditions de suppression : ') + projectName"
        [attr.aria-describedby]="tooltipId" (focus)="tooltipOpen = true" (blur)="tooltipOpen = false"
        (keydown.escape)="tooltipOpen = false; $event.stopPropagation()" [eduPilotAction]="effectiveTarget.type === 'PROJECT' ? 'PROJECT_MANAGE' : (effectiveTarget.type === 'SCENARIO' || effectiveTarget.type === 'VERSION' ? 'SCENARIO_DELETE' : 'CATALOG_MANAGE')" [securityProject]="effectiveTarget.projectId" (click)="activate()">
        <svg class="trash-2" xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24"
          fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <path d="M3 6h18M19 6v14a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V6M8 6V4a1 1 0 0 1 1-1h6a1 1 0 0 1 1 1v2M10 11v6M14 11v6" />
        </svg>
      </button>
      <span role="tooltip" [id]="tooltipId" class="deletion-tooltip" [class.is-visible]="tooltipOpen">{{tooltip}}</span>
    </span>
    <app-delete-action #confirmation [target]="effectiveTarget" [showTrigger]="false" [displayName]="projectName" [projectMode]="!target" [eligibilityMode]="!!target"
      (deleted)="deleted.emit()" (checked)="onChecked($event)" (checkFailed)="onFailed($event)" />
  `,
  styles: [`
    :host{display:inline-flex;align-items:center;flex:none}.project-delete-control{position:relative;display:inline-flex}
    .trash-action{min-width:38px;min-height:38px;padding:8px;color:var(--color-text-secondary)}
    .trash-action.is-allowed,.trash-action.is-allowed:hover{color:var(--color-status-danger-text)}.trash-action[aria-disabled=true],.trash-action[aria-disabled=true]:hover{cursor:help;color:var(--color-text-secondary)}
    .trash-action:focus-visible{outline:var(--ui-focus);outline-offset:3px}
    .deletion-tooltip{position:absolute;z-index:25;right:0;top:100%;width:max-content;max-width:min(320px,calc(100vw - 40px));padding:9px 12px;border:1px solid var(--color-border-separator);border-radius:8px;box-shadow:var(--box-shadow-soft);background:var(--color-surface);color:var(--color-text-primary);font-size:13px;line-height:1.5;white-space:normal;overflow-wrap:anywhere;visibility:hidden;pointer-events:none}
    .deletion-tooltip.is-visible{visibility:visible;pointer-events:auto}
  `]
})
export class DeleteIconComponent implements OnChanges, OnDestroy {
  @Input() projectId = '';
  @Input() target?: DeletionKey;
  @Input() revision: string | number = '';
  @Input() actionLabel = 'Supprimer le projet';
  @Input({ required: true }) projectName!: string;
  @Input() state: DeletionState = { status: 'checking' };
  @Output() deleted = new EventEmitter<void>();
  @Output() checked = new EventEmitter<DeletionOptions>();
  @Output() checkFailed = new EventEmitter<unknown>();
  @ViewChild('confirmation') confirmation?: DeleteActionComponent;
  tooltipOpen = false;
  private readonly injector = inject(Injector);
  private readonly cancel$ = new Subject<void>();
  private signature = '';
  private projectTarget: DeletionKey = { projectId: '', type: 'PROJECT' };
  get effectiveTarget(): DeletionKey {
    const key = this.target ?? { projectId: this.projectId, type: 'PROJECT' };
    if (JSON.stringify(key) !== JSON.stringify(this.projectTarget)) this.projectTarget = { ...key };
    return this.projectTarget;
  }
  ngOnChanges(): void {
    if (!this.target) return; // Projects keeps its existing parent-managed loading strategy.
    const signature = JSON.stringify([this.target.projectId, this.target.type, this.target.parentId, this.target.itemId, this.revision]);
    if (signature === this.signature) return;
    this.signature = signature;
    this.cancel$.next(); this.confirmation?.close(); this.tooltipOpen = false;
    this.verify();
  }
  private verify(open = false): void {
    this.cancel$.next(); this.state = { status: 'checking' };
    this.injector.get(DeletionCheckQueue).check(this.effectiveTarget).pipe(takeUntil(this.cancel$)).subscribe({
      next: options => { this.onChecked(options); if (open) { if (options.allowed) this.confirmation?.openVerified(options); else this.tooltipOpen = true; } },
      error: error => { this.onFailed(error); if (open) this.tooltipOpen = true; }
    });
  }
  onChecked(options: DeletionOptions): void {
    if (this.target) this.state = { status: 'ready', options };
    this.checked.emit(options);
  }
  onFailed(error: unknown): void {
    if (this.target) this.state = { status: 'unavailable', reason: deletionFailure(error as Parameters<typeof deletionFailure>[0]) };
    this.checkFailed.emit(error);
  }
  ngOnDestroy(): void { this.cancel$.next(); this.cancel$.complete(); }
  get tooltipId(): string { return 'project-deletion-tooltip-' + [this.effectiveTarget.projectId, this.effectiveTarget.type, this.effectiveTarget.parentId, this.effectiveTarget.itemId].filter(Boolean).join('-'); }
  get allowed(): boolean { return this.state.status === 'ready' && this.state.options?.allowed === true; }
  get tooltip(): string {
    if (this.state.status === 'checking') return 'Vérification des conditions de suppression…';
    if (this.allowed) return this.actionLabel;
    if (this.state.status === 'ready' && this.state.options?.blockers.length)
      return 'Suppression impossible : ' + this.state.options.blockers.join(' ');
    return this.state.reason || 'Impossible de vérifier les conditions de suppression. Réessayez ultérieurement.';
  }
  activate(): void {
    if (!this.allowed) { this.tooltipOpen = true; return; }
    this.tooltipOpen = false;
    if (!this.target) { this.confirmation?.openDialog(); return; }
    // Fresh server check BEFORE showing confirmation. A stale red icon cannot open it.
    this.verify(true);
  }
}
