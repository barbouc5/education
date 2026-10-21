import { Routes } from '@angular/router';

import { ScenariosComponent } from './features/scenarios/scenarios.component';
import { ProjectsComponent } from './features/projects/projects.component';
import { RobotCatalogComponent } from './features/robot-catalog/robot-catalog.component';
import { ScenarioLibraryComponent } from './features/scenario-library/scenario-library.component';
import { ExecutionHistoryComponent } from './features/execution-history/execution-history.component';
import { ExecutionComparisonComponent } from './features/execution-comparison/execution-comparison.component';

export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'scenarios' },
  { path: 'scenarios', component: ScenariosComponent, title: 'Scénarios Robot | EduPilot Test' },
  { path: 'projects', component: ProjectsComponent, title: 'Projets | EduPilot Test' },
  { path: 'robot-catalog', component: RobotCatalogComponent, title: 'Catalogues Robot | EduPilot Test' },
  { path: 'scenario-library', component: ScenarioLibraryComponent, title: 'Scénarios versionnés | EduPilot Test' },
  { path: 'execution-history/compare', component: ExecutionComparisonComponent, title: 'Comparaison des exécutions | EduPilot Test' },
  { path: 'execution-history', component: ExecutionHistoryComponent, title: 'Historique des exécutions | EduPilot Test' },
  { path: '**', redirectTo: 'scenarios' }
];
