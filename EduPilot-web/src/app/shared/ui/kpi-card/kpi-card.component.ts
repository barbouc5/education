import { Component, Input } from '@angular/core';
import { CommonModule } from '@angular/common'; // Import CommonModule

@Component({
  selector: 'app-kpi-card',
  standalone: true,
  imports: [CommonModule], // Add CommonModule to imports
  template: `
    <article class="metric-card glass-panel">
      <div class="metric-icon">{{ icon }}</div>
      <div>
        <span>{{ label }}</span>
        <strong>{{ value }}</strong>
        <small>{{ trend }}</small>
      </div>
    </article>
  `
})
export class KpiCardComponent {
  @Input() icon = 'S';
  @Input() label = '';
  @Input() value: string | number = '';
  @Input() trend = '';
}