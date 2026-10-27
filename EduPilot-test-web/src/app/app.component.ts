import { Component, inject, OnInit } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { ProjectContextService } from './core/services/project-context.service';

interface TestPlatformNavItem {
  label: string;
  route: string;
  enabled: boolean;
}

export const TEST_PLATFORM_NAVIGATION: TestPlatformNavItem[] = [
  { label: 'Scénarios', route: '/scenarios', enabled: true },
  { label: 'Historique', route: '/execution-history', enabled: true },
  { label: 'Projets', route: '/projects', enabled: true },
  { label: 'Catalogues Robot', route: '/robot-catalog', enabled: true },
  { label: 'Campagnes', route: '/campaigns', enabled: false },
  { label: 'Modeler', route: '/modeler', enabled: false }
];

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [RouterLink, RouterLinkActive, RouterOutlet],
  template: `
    <header class="topbar">
      <a class="brand" routerLink="/scenarios" aria-label="Accueil EduPilot Test">
        <span class="brand-mark">ET</span>
        <span><strong>EduPilot Test</strong><small>Plateforme BA</small></span>
      </a>
      <nav aria-label="Navigation principale">
        @for (item of navigation; track item.route) {
          @if (item.enabled) {
            <a [routerLink]="item.route" routerLinkActive="active">{{ item.label }}</a>
          } @else {
            <span class="coming-soon" [attr.title]="item.label + ' — bientôt disponible'">{{ item.label }}</span>
          }
        }
      </nav>
    </header>
    <main class="page"><router-outlet /></main>
  `
})
export class AppComponent implements OnInit {
  readonly navigation = TEST_PLATFORM_NAVIGATION;
  private readonly context = inject(ProjectContextService);

  ngOnInit(): void {
    this.context.load();
  }
}
