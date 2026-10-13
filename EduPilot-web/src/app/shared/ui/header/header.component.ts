import { Component } from '@angular/core';
import { CommonModule } from '@angular/common';

@Component({
  selector: 'app-header',
  standalone: true,
  imports: [CommonModule],
  template: `
    <header class="main-header glass-panel">
      <div class="header-content">
        <div class="header-logo">
          <!-- Logo ou Titre de l'application si nécessaire -->
        </div>
        <div class="header-actions">
          <button class="icon-button" title="Notifications">🔔</button>
          <button class="icon-button" title="Aide">❓</button>
        </div>
      </div>
    </header>
  `,
  styles: [`
    .main-header {
      height: 64px;
      padding: 0 1.5rem;
      display: flex;
      align-items: center;
      margin-bottom: 1.5rem;
    }
    .header-content {
      width: 100%;
      display: flex;
      justify-content: space-between;
      align-items: center;
    }
    .header-actions {
      display: flex;
      align-items: center;
      gap: 1rem;
    }
    .icon-button {
      background: none;
      border: none;
      color: var(--text-color-secondary);
      font-size: 1.2rem;
      cursor: pointer;
      padding: 0.5rem;
      border-radius: 50%;
      transition: background 0.2s;
    }
    .icon-button:hover {
      background: rgba(255, 255, 255, 0.1);
    }
  `]
})
export class HeaderComponent {}
