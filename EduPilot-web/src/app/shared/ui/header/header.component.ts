import { CommonModule } from '@angular/common';
import { Component, Input } from '@angular/core';

@Component({
  selector: 'app-header',
  standalone: true,
  imports: [CommonModule],
  template: `
    <header class="topbar glass-panel">
      <div>
        <p class="eyebrow">{{ eyebrow }}</p>
        <h1>{{ title }}</h1>
      </div>
      <div class="topbar-actions">
        <button type="button" class="icon-button" aria-label="Notifications">N</button>
        <button type="button" class="primary-button">Nouvelle action</button>
      </div>
    </header>
  `
})
export class HeaderComponent {
  @Input() eyebrow = 'Plateforme EdTech';
  @Input() title = 'Gestion scolaire augmentee';
}