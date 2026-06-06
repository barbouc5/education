import { CommonModule } from '@angular/common';
import { Component, Input } from '@angular/core';

@Component({
  selector: 'app-stat-card',
  standalone: true,
  imports: [CommonModule],
  template: `
    <div class="insight" [class]="level">
      <b>{{ title }}</b>
      <p>{{ description }}</p>
    </div>
  `
})
export class StatCardComponent {
  @Input() title = '';
  @Input() description = '';
  @Input() level = ''; // e.g., 'warning', 'critical', or default
}