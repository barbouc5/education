import { Component, Input } from '@angular/core';

@Component({
  selector: 'app-page-header',
  standalone: true,
  template: `
    <section class="page-header" [class.page-header--compact]="compact">
      <div>
        <p class="eyebrow">{{ eyebrow }}</p>
        <h1>{{ title }}</h1>
        <p>{{ subtitle }}</p>
      </div>
      <ng-content />
    </section>
  `
})
export class PageHeaderComponent {
  @Input() compact = false;
  @Input({ required: true }) eyebrow = '';
  @Input({ required: true }) title = '';
  @Input({ required: true }) subtitle = '';
}
