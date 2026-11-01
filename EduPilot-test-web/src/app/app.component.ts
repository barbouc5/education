import { Component, inject, OnInit, OnDestroy } from '@angular/core';
import { NavigationStart, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Subject, takeUntil } from 'rxjs';
import { UiNotificationService } from './shared/ui/ui-notification.service';
import { UiToastOutletComponent } from './shared/ui/ui-toast.component';
import { CommonModule } from '@angular/common';
import { distinctUntilChanged, map } from 'rxjs';
import { SecurityContextService } from './core/services/security-context.service';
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
  { label: 'Catalogues', route: '/robot-catalog', enabled: true },
  { label: 'Campagnes', route: '/campaigns', enabled: false },
  { label: 'Modeler', route: '/modeler', enabled: false }
];

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [CommonModule, UiToastOutletComponent, RouterLink, RouterLinkActive, RouterOutlet],
  template: `
    <a class="skip-link" href="#main-content">Aller au contenu</a>
    <header class="topbar">
      <a class="brand" routerLink="/scenarios" aria-label="Accueil MBA Pilote Tests">
        <span class="brand-mark" aria-hidden="true">MBA</span>
        <span><strong>MBA Pilote Tests</strong><small>Plateforme BA</small></span>
      </a>
      <nav aria-label="Navigation principale">
        @for (item of navigation; track item.route) {
          @if (item.enabled) {
            <a [routerLink]="item.route" routerLinkActive #active="routerLinkActive"
              [class.active]="active.isActive || isScenarioDetail(item.route)"
              [attr.aria-current]="active.isActive || isScenarioDetail(item.route) ? 'page' : null">{{ item.label }}</a>
          } @else {
            <span class="coming-soon" aria-disabled="true" [attr.title]="item.label + ' — fonctionnalité indisponible'">{{ item.label }}</span>
          }
        }
      </nav>
    </header>
    <app-ui-toast-outlet />
    <aside role="alert" *ngIf="security.states$.value[security.selectedProject]?.error as securityError">
      {{securityError}} <button type="button" (click)="security.load()">Réessayer les autorisations</button>
    </aside>
    <main class="page" id="main-content" tabindex="-1"><router-outlet /></main>
  `
})
export class AppComponent implements OnInit, OnDestroy {
  readonly notifications = inject(UiNotificationService);
  readonly security = inject(SecurityContextService);
  private readonly destroy$ = new Subject<void>();
  readonly navigation = TEST_PLATFORM_NAVIGATION;
  private readonly router = inject(Router);
  isScenarioDetail(route: string): boolean { return route === '/scenarios' && (this.router.url ?? '').startsWith('/scenario-library/'); }
  private readonly context = inject(ProjectContextService);

  ngOnInit(): void {
    this.router.events.pipe(takeUntil(this.destroy$)).subscribe(event => {
      if (event instanceof NavigationStart) this.notifications.dismiss();
    });
    this.context.project$.pipe(map(project => project?.id), distinctUntilChanged(), takeUntil(this.destroy$))
      .subscribe(projectId => this.security.selectProject(projectId));
    this.context.load();
  }
  ngOnDestroy(): void { this.destroy$.next(); this.destroy$.complete(); this.notifications.dismiss(); }
}
