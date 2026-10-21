import { Injectable } from '@angular/core';
import { BehaviorSubject, combineLatest, map } from 'rxjs';

import { TestEnvironment, TestProject } from '../models/project.models';
import { TestProjectService } from './test-project.service';

@Injectable({ providedIn: 'root' })
export class ProjectContextService {
  private readonly projectKey = 'edupilot-current-project';
  private readonly environmentKey = 'edupilot-current-environment';
  readonly projects$ = new BehaviorSubject<TestProject[]>([]);
  readonly environments$ = new BehaviorSubject<TestEnvironment[]>([]);
  readonly project$ = new BehaviorSubject<TestProject | undefined>(undefined);
  readonly environment$ = new BehaviorSubject<TestEnvironment | undefined>(undefined);
  readonly ready$ = combineLatest([this.project$, this.environment$]).pipe(
    map(([project, environment]) => !!project?.active && !!project.robotConfigured && !!environment?.active)
  );

  constructor(private readonly api: TestProjectService) {}

  load(): void {
    this.api.listProjects().subscribe((projects) => {
      this.projects$.next(projects);
      const saved = localStorage.getItem(this.projectKey);
      this.selectProject(projects.find((item) => item.id === saved) ?? projects.find((item) => item.active));
    });
  }

  refresh(): void { this.load(); }

  selectProject(project: TestProject | undefined): void {
    this.project$.next(project);
    this.environment$.next(undefined);
    this.environments$.next([]);
    if (!project) return;
    localStorage.setItem(this.projectKey, project.id);
    this.api.listEnvironments(project.id).subscribe((environments) => {
      this.environments$.next(environments);
      const saved = localStorage.getItem(this.environmentKey);
      this.selectEnvironment(environments.find((item) => item.id === saved)
        ?? environments.find((item) => item.active));
    });
  }

  selectEnvironment(environment: TestEnvironment | undefined): void {
    if (environment && environment.projectId !== this.project$.value?.id) return;
    this.environment$.next(environment);
    if (environment) localStorage.setItem(this.environmentKey, environment.id);
  }
}
