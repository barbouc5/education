import { CommonModule } from '@angular/common';
import { Component, Input } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';

interface NavItem {
  label: string;
  route: string;
  icon: string;
}

@Component({
  selector: 'app-sidebar',
  standalone: true,
  imports: [CommonModule, RouterLink, RouterLinkActive],
  template: `
    <aside class="sidebar">
      <a class="brand" routerLink="/dashboard" aria-label="Scholar MBA dashboard">
        <span class="brand-mark">S</span>
        <span>
          <strong>Scholar IA</strong>
          <small>AI School OS</small>
        </span>
      </a>

      <nav class="nav">
        <a *ngFor="let item of nav"
           [routerLink]="item.route"
           routerLinkActive="active"
           [routerLinkActiveOptions]="{ exact: item.route === '/dashboard' }">
          <span class="nav-icon">{{ item.icon }}</span>
          <span>{{ item.label }}</span>
        </a>
      </nav>

      <section class="ai-status glass-panel">
        <span class="pulse"></span>
        <div>
          <strong>IA active</strong>
          <small>Analyse pedagogique temps reel</small>
        </div>
      </section>
    </aside>
  `
})
export class SidebarComponent {
  @Input() nav: NavItem[] = [];
}