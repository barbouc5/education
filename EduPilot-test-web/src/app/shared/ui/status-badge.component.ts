import { Component, Input } from '@angular/core';

/** Displays the supplied server status; never derives admission or certification. */
@Component({
  selector: 'app-status-badge', standalone: true,
  template: `<span class="ui-badge" [attr.data-tone]="tone" [attr.data-status]="status">{{ status }}</span>`
})
export class StatusBadgeComponent {
  @Input({ required: true }) status!: string;
  get tone(): string {
    if (['PASSED', 'PUBLISHED', 'ACTIVE', 'ELIGIBLE', 'VERIFIED'].includes(this.status)) return 'success';
    if (['FAILED', 'ERROR', 'TIMED_OUT', 'REJECTED'].includes(this.status)) return 'danger';
    if (['UNKNOWN', 'DRAFT', 'BLOCKED'].includes(this.status)) return 'warning';
    if (['STARTING', 'QUEUED', 'RUNNING', 'RESERVED', 'ARTIFACT_READY'].includes(this.status)) return 'info';
    return 'neutral';
  }
}
