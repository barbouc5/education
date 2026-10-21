import { CommonModule } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { finalize } from 'rxjs';

import { EnvironmentPayload, ProjectPayload, TestEnvironment, TestProject } from '../../core/models/project.models';
import { ProjectContextService } from '../../core/services/project-context.service';
import { TestProjectService } from '../../core/services/test-project.service';
import { PageHeaderComponent } from '../../shared/ui/page-header.component';

@Component({
  selector: 'app-projects',
  standalone: true,
  imports: [CommonModule, FormsModule, PageHeaderComponent],
  template: `
    <app-page-header eyebrow="Configuration" title="Projets de test"
      subtitle="Gérez les applications cibles et leurs environnements d’exécution."></app-page-header>

    <section class="admin-panel glass-panel">
      <label>Jeton administrateur de développement
        <input type="password" [ngModel]="adminToken" (ngModelChange)="saveToken($event)"
          autocomplete="off" placeholder="X-EduPilot-Admin-Token">
      </label>
      <small>Conservé uniquement dans sessionStorage et envoyé seulement sur les opérations d’écriture.</small>
    </section>

    <section class="project-layout">
      <aside class="glass-panel project-list">
        <div class="section-heading"><h3>Projets</h3><button class="secondary-button" (click)="newProject()">Nouveau</button></div>
        <button class="project-item" *ngFor="let project of projects" (click)="editProject(project)"
          [class.selected]="selectedProject?.id === project.id">
          <strong>{{ project.name }}</strong><small>{{ project.technicalKey }}</small>
          <span [class.ready]="project.robotConfigured">
            {{ project.robotConfigured ? 'Robot prêt' : 'Configuration Robot à venir' }}
          </span>
        </button>
      </aside>

      <div class="configuration-column">
        <form class="glass-panel form-panel" (ngSubmit)="saveProject()">
          <h3>{{ selectedProject ? 'Modifier le projet' : 'Créer un projet' }}</h3>
          <div class="form-grid">
            <label>Identifiant technique<input name="technicalKey" [(ngModel)]="projectDraft.technicalKey"
              pattern="[a-z][a-z0-9-]{1,49}" required [disabled]="!!selectedProject"></label>
            <label>Nom<input name="name" [(ngModel)]="projectDraft.name" maxlength="120" required></label>
            <label>Type d’application<input name="applicationType" [(ngModel)]="projectDraft.applicationType"
              pattern="[A-Z][A-Z0-9_]{1,39}" required></label>
            <label class="checkbox"><input type="checkbox" name="active" [(ngModel)]="projectDraft.active"> Actif</label>
            <label class="wide">Description<textarea name="description" [(ngModel)]="projectDraft.description"
              maxlength="1000" rows="3"></textarea></label>
          </div>
          <p class="warning" *ngIf="selectedProject && !selectedProject.robotConfigured">
            Ce projet n’est pas encore configuré pour Robot Framework. La génération et l’exécution restent désactivées.
          </p>
          <button class="primary-button" [disabled]="saving">Enregistrer le projet</button>
        </form>

        <section class="glass-panel form-panel" *ngIf="selectedProject">
          <div class="section-heading"><h3>Environnements</h3><button class="secondary-button" (click)="newEnvironment()">Nouveau</button></div>
          <button class="environment-item" *ngFor="let environment of environments"
            (click)="editEnvironment(environment)">
            <strong>{{ environment.code }} — {{ environment.name }}</strong>
            <small>Navigateur : {{ environment.browserBaseUrl }}</small>
            <small>Runner : {{ environment.runnerBaseUrl }}</small>
          </button>
          <form class="environment-form" *ngIf="showEnvironmentForm" (ngSubmit)="saveEnvironment()">
            <div class="form-grid">
              <label>Code<input name="code" [(ngModel)]="environmentDraft.code" required
                pattern="[A-Z][A-Z0-9_]{1,19}" [disabled]="!!selectedEnvironment"></label>
              <label>Nom<input name="environmentName" [(ngModel)]="environmentDraft.name" required></label>
              <label class="wide">URL navigateur<input name="browserBaseUrl"
                [(ngModel)]="environmentDraft.browserBaseUrl" required placeholder="http://localhost:4200"></label>
              <label class="wide">URL Robot Runner<input name="runnerBaseUrl"
                [(ngModel)]="environmentDraft.runnerBaseUrl" required placeholder="http://web"></label>
              <label class="checkbox"><input type="checkbox" name="environmentActive"
                [(ngModel)]="environmentDraft.active"> Actif</label>
            </div>
            <button class="primary-button" [disabled]="saving">Enregistrer l’environnement</button>
          </form>
        </section>
      </div>
    </section>
    <p class="error-panel" role="alert" *ngIf="message">{{ message }}</p>
  `,
  styles: [`
    .admin-panel, .form-panel, .project-list { padding: 20px; }
    .admin-panel { display: flex; align-items: end; gap: 16px; flex-wrap: wrap; }
    .admin-panel label { flex: 1; min-width: 280px; }
    .admin-panel small { color: var(--color-text-secondary); }
    .project-layout { display: grid; grid-template-columns: minmax(240px, 320px) 1fr; gap: 18px; }
    .configuration-column { display: grid; gap: 18px; }
    .section-heading { display: flex; justify-content: space-between; align-items: center; gap: 12px; }
    .project-item, .environment-item { display: grid; width: 100%; gap: 4px; margin-top: 10px; padding: 12px;
      border: 1px solid var(--color-border-separator); border-radius: 10px; text-align: left; background: #fff; }
    .project-item.selected { border-color: var(--color-accent-indigo); background: #eef2ff; }
    .project-item small, .environment-item small { color: var(--color-text-secondary); }
    .project-item span { color: var(--color-status-warning-text); font-size: 12px; }
    .project-item span.ready { color: var(--color-status-success-text); }
    .form-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 14px; margin-bottom: 16px; }
    label { display: grid; gap: 6px; font-weight: 600; }
    input, textarea { width: 100%; padding: 10px; border: 1px solid var(--color-border-separator); border-radius: 8px; }
    .wide { grid-column: 1 / -1; }.checkbox { display: flex; align-items: center; }.checkbox input { width: auto; }
    .warning { padding: 12px; color: var(--color-status-warning-text); background: var(--color-status-warning-bg); border-radius: 8px; }
    .environment-form { margin-top: 18px; padding-top: 18px; border-top: 1px solid var(--color-border-separator); }
    .error-panel { padding: 14px; color: var(--color-status-danger-text); }
    @media (max-width: 850px) { .project-layout, .form-grid { grid-template-columns: 1fr; }.wide { grid-column: auto; } }
  `]
})
export class ProjectsComponent implements OnInit {
  private readonly api = inject(TestProjectService);
  private readonly context = inject(ProjectContextService);
  projects: TestProject[] = [];
  environments: TestEnvironment[] = [];
  selectedProject?: TestProject;
  selectedEnvironment?: TestEnvironment;
  adminToken = this.api.getAdminToken();
  saving = false;
  message = '';
  showEnvironmentForm = false;
  projectDraft: ProjectPayload = this.emptyProject();
  environmentDraft: EnvironmentPayload = this.emptyEnvironment();

  ngOnInit(): void { this.loadProjects(); }
  saveToken(value: string): void { this.adminToken = value; this.api.setAdminToken(value); }
  newProject(): void { this.selectedProject = undefined; this.environments = []; this.projectDraft = this.emptyProject(); }
  editProject(project: TestProject): void {
    this.selectedProject = project; this.projectDraft = { ...project }; this.showEnvironmentForm = false;
    this.api.listEnvironments(project.id).subscribe((items) => this.environments = items);
  }
  saveProject(): void {
    this.saving = true; this.message = '';
    const operation = this.selectedProject
      ? this.api.updateProject(this.selectedProject.id, this.projectDraft)
      : this.api.createProject(this.projectDraft);
    operation.pipe(finalize(() => this.saving = false)).subscribe({
      next: (project) => { this.loadProjects(project.id); this.context.refresh(); },
      error: (error: HttpErrorResponse) => this.message = this.projectErrorMessage(error)
    });
  }
  newEnvironment(): void { this.selectedEnvironment = undefined; this.environmentDraft = this.emptyEnvironment(); this.showEnvironmentForm = true; }
  editEnvironment(environment: TestEnvironment): void {
    this.selectedEnvironment = environment; this.environmentDraft = { ...environment }; this.showEnvironmentForm = true;
  }
  saveEnvironment(): void {
    if (!this.selectedProject) return;
    this.saving = true; this.message = '';
    const operation = this.selectedEnvironment
      ? this.api.updateEnvironment(this.selectedProject.id, this.selectedEnvironment.id, this.environmentDraft)
      : this.api.createEnvironment(this.selectedProject.id, this.environmentDraft);
    operation.pipe(finalize(() => this.saving = false)).subscribe({
      next: () => { this.editProject(this.selectedProject!); this.context.refresh(); },
      error: () => this.message = 'Environnement refusé. Vérifiez les URLs, l’appartenance et le jeton.'
    });
  }
  private loadProjects(selectId?: string): void {
    this.api.listProjects().subscribe((projects) => {
      this.projects = projects;
      const selected = projects.find((item) => item.id === selectId);
      if (selected) this.editProject(selected);
    });
  }
  private emptyProject(): ProjectPayload {
    return { technicalKey: '', name: '', description: '', applicationType: 'WEB', active: true, configurationVersion: 1 };
  }
  private emptyEnvironment(): EnvironmentPayload {
    return { code: 'LOCAL', name: 'Local', browserBaseUrl: '', runnerBaseUrl: '', active: true };
  }

  private projectErrorMessage(error: HttpErrorResponse): string {
    if (error.status === 401) return 'Jeton administrateur absent ou incorrect.';
    if (error.status === 503) return 'API d’administration désactivée : configurez EDUPILOT_ADMIN_TOKEN.';
    if (error.error?.message) {
      const field = error.error.field ? ` (${error.error.field})` : '';
      return `${error.error.message}${field}`;
    }
    return 'Enregistrement refusé. Vérifiez le projet et réessayez.';
  }
}
