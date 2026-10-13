import { Routes } from '@angular/router';

import { DashboardComponent } from './dashboard/dashboard.component';
import { ElevesComponent } from './eleves/eleves.component';
import { ClassesComponent } from './classes/classes.component';
import { EnseignantsComponent } from './enseignants/enseignants.component';
import { CoursComponent } from './cours/cours.component';
import { NotesComponent } from './notes/notes.component';
import { AbsencesComponent } from './absences/absences.component';
import { BulletinsComponent } from './bulletins/bulletins.component';
import { IaComponent } from './ia/ia.component';
import { AdministrationComponent } from './administration/administration.component';
import { ScenariosComponent } from './scenarios/scenarios.component';

export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'dashboard' },
  { path: 'dashboard', component: DashboardComponent, title: 'Dashboard | Scholar MBA' },
  { path: 'eleves', component: ElevesComponent, title: 'Eleves | Scholar MBA' },
  { path: 'classes', component: ClassesComponent, title: 'Classes | Scholar MBA' },
  { path: 'enseignants', component: EnseignantsComponent, title: 'Enseignants | Scholar MBA' },
  { path: 'cours', component: CoursComponent, title: 'Cours | Scholar MBA' },
  { path: 'notes', component: NotesComponent, title: 'Notes | Scholar MBA' },
  { path: 'absences', component: AbsencesComponent, title: 'Absences | Scholar MBA' },
  { path: 'bulletins', component: BulletinsComponent, title: 'Bulletins | Scholar MBA' },
  { path: 'ia', component: IaComponent, title: 'IA | Scholar MBA' },
  { path: 'scenarios', component: ScenariosComponent, title: 'Scenarios Robot | Scholar MBA' },
  { path: 'administration', component: AdministrationComponent, title: 'Administration | Scholar MBA' },
  { path: '**', redirectTo: 'dashboard' }
];
