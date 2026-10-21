import { Component, OnInit } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { TestEnvironment, TestProject } from './core/models/project.models';
import { ProjectContextService } from './core/services/project-context.service';

interface TestPlatformNavItem {
  label: string;
  route: string;
  enabled: boolean;
}

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [FormsModule, RouterLink, RouterLinkActive, RouterOutlet],
  template: `
    <header class="topbar">
      <a class="brand" routerLink="/scenarios" aria-label="Accueil EduPilot Test">
        <span class="brand-mark">ET</span>
        <span><strong>EduPilot Test</strong><small>Plateforme BA</small></span>
      </a>
      <div class="context-selector" aria-label="Contexte de test">
        <select aria-label="Projet courant" [ngModel]="selectedProject?.id" (ngModelChange)="changeProject($event)">
          @for (project of projects; track project.id) { <option [value]="project.id">{{ project.name }}</option> }
        </select>
        <select aria-label="Environnement courant" [ngModel]="selectedEnvironment?.id"
          (ngModelChange)="changeEnvironment($event)">
          @for (environment of environments; track environment.id) {
            <option [value]="environment.id">{{ environment.code }}</option>
          }
        </select>
      </div>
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
  readonly navigation: TestPlatformNavItem[] = [
    { label: 'Scénarios', route: '/scenarios', enabled: true },
    { label: 'Scénarios versionnés', route: '/scenario-library', enabled: true },
    { label: 'Historique', route: '/execution-history', enabled: true },
    { label: 'Projets', route: '/projects', enabled: true },
    { label: 'Catalogues Robot', route: '/robot-catalog', enabled: true },
    { label: 'Campagnes', route: '/campaigns', enabled: false },
    { label: 'Modeler', route: '/modeler', enabled: false }
  ];

  projects: TestProject[] = [];
  environments: TestEnvironment[] = [];
  selectedProject?: TestProject;
  selectedEnvironment?: TestEnvironment;

  constructor(private readonly context: ProjectContextService) {}

  ngOnInit(): void {
    this.context.projects$.subscribe((items) => this.projects = items);
    this.context.environments$.subscribe((items) => this.environments = items);
    this.context.project$.subscribe((item) => this.selectedProject = item);
    this.context.environment$.subscribe((item) => this.selectedEnvironment = item);
    this.context.load();
  }

  changeProject(id: string): void { this.context.selectProject(this.projects.find((item) => item.id === id)); }
  changeEnvironment(id: string): void {
    this.context.selectEnvironment(this.environments.find((item) => item.id === id));
  }
}
