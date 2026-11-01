import { Injectable } from '@angular/core';
import { BehaviorSubject, combineLatest, map } from 'rxjs';

import { TestEnvironment, TestProject } from '../models/project.models';
import { TestProjectService } from './test-project.service';

@Injectable({ providedIn: 'root' })
export class ProjectContextService {
  private projectLoadGeneration = 0;
  readonly projects$ = new BehaviorSubject<TestProject[]>([]);
  readonly environments$ = new BehaviorSubject<TestEnvironment[]>([]);
  readonly project$ = new BehaviorSubject<TestProject | undefined>(undefined);
  readonly environment$ = new BehaviorSubject<TestEnvironment | undefined>(undefined);
  readonly ready$ = combineLatest([this.project$, this.environment$]).pipe(
    map(([project, environment]) => !!project?.active && !!project.robotConfigured && !!environment?.active)
  );

  constructor(private readonly api: TestProjectService) {}

  load(): void {
    const generation = ++this.projectLoadGeneration;
    this.api.listProjects().subscribe((projects) => {
      if (generation !== this.projectLoadGeneration) return;
      this.projects$.next(projects);
      // A URL consumer may select its project synchronously when this list arrives.
      // Preserve that explicit selection instead of overwriting it with the fallback.
      if (generation !== this.projectLoadGeneration) return;
      const active = projects.filter(item => item.active);
      const selected = active.find(item => item.id === this.project$.value?.id)
        ?? (active.length === 1 ? active[0] : undefined);
      this.selectProject(selected);
    });
  }

  refresh(): void { this.load(); }

  selectProject(project: TestProject | undefined): void {
    this.projectLoadGeneration++;
    this.project$.next(project);
    this.environment$.next(undefined);
    this.environments$.next([]);
  }

  selectEnvironment(environment: TestEnvironment | undefined): void {
    if (environment && environment.projectId !== this.project$.value?.id) return;
    this.environment$.next(environment);
  }
}
