import { Component, Input } from '@angular/core';

@Component({
  selector: 'app-ui-message', standalone: true,
  template: `<div class="ui-message" [attr.data-tone]="tone" [attr.role]="tone === 'danger' ? 'alert' : 'status'"
    [attr.aria-live]="tone === 'danger' ? 'assertive' : 'polite'"><ng-content /></div>`
})
export class UiMessageComponent {
  @Input() tone: 'info' | 'success' | 'warning' | 'danger' = 'info';
}
