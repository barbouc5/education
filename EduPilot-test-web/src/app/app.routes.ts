import { inject } from '@angular/core';
import { ActivatedRouteSnapshot, Router, Routes, UrlTree } from '@angular/router';

import { ScenarioWorkflowCenterComponent } from './features/scenarios/scenario-workflow-center.component';
import { ProjectsComponent } from './features/projects/projects.component';
import { RobotCatalogComponent } from './features/robot-catalog/robot-catalog.component';
import { ExecutionHistoryComponent } from './features/execution-history/execution-history.component';
import { ExecutionComparisonComponent } from './features/execution-comparison/execution-comparison.component';
import { ScenarioVersionComponent } from './features/scenario-library/scenario-version.component';
import { ExecutionDetailComponent } from './features/versioned-executions/execution-detail.component';

type CompatibilityRoute = Pick<ActivatedRouteSnapshot, 'queryParams' | 'fragment'>;

/** Preserve query context from legacy Preview links while entering the unified workflow. */
export function previewCompatibilityRedirect(route: CompatibilityRoute): UrlTree {
  return compatibilityScenarioUrl(route, true);
}

/** Preserve project/scenario/version context from legacy library links. */
export function libraryCompatibilityRedirect(route: CompatibilityRoute): UrlTree {
  return compatibilityScenarioUrl(route, false);
}

function compatibilityScenarioUrl(route: CompatibilityRoute, previewMode: boolean): UrlTree {
  const queryParams = { ...(route.queryParams ?? {}) };
  if (previewMode) queryParams['mode'] = 'ai';
  return inject(Router).createUrlTree(['/scenarios'], {
    queryParams,
    fragment: route.fragment ?? undefined
  });
}

export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'scenarios' },
  { path: 'scenarios', component: ScenarioWorkflowCenterComponent, title: 'Scénarios | MBA Pilote Tests' },
  { path: 'scenario-workbench/new', pathMatch: 'full', redirectTo: previewCompatibilityRedirect },
  { path: 'projects', component: ProjectsComponent, title: 'Projets | MBA Pilote Tests' },
  { path: 'robot-catalog', component: RobotCatalogComponent, title: 'Catalogues Robot | MBA Pilote Tests' },
  { path: 'scenario-library', pathMatch: 'full', redirectTo: libraryCompatibilityRedirect },
  { path: 'scenario-library/:scenarioId/versions/:versionId', component: ScenarioVersionComponent, title: 'Version du scénario | MBA Pilote Tests' },
  { path: 'execution-history/compare', component: ExecutionComparisonComponent, title: 'Comparaison des exécutions | MBA Pilote Tests' },
  { path: 'execution-history/:executionId', component: ExecutionDetailComponent, title: 'Détail de l’exécution | MBA Pilote Tests' },
  { path: 'execution-history', component: ExecutionHistoryComponent, title: 'Historique des exécutions | MBA Pilote Tests' },
  { path: '**', redirectTo: 'scenarios' }
];
