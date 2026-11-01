import { Component, Input } from '@angular/core';

@Component({
  selector: 'app-ui-state', standalone: true,
  template: `<div class="ui-state" role="status" [attr.aria-busy]="kind === 'loading'">
    <span class="ui-state-icon" aria-hidden="true">{{ kind === 'loading' ? '…' : '—' }}</span>
    <div><strong>{{ title }}</strong><p><ng-content /></p></div>
  </div>`
})
export class UiStateComponent {
  @Input() kind: 'loading' | 'empty' = 'empty';
  @Input({ required: true }) title!: string;
}
