import 'zone.js/node';
import '@angular/compiler';
import { SecurityContextService } from '../../core/services/security-context.service';
import { securityContextFixtureProvider } from '../../core/testing/security-context.fixture';
import { ScenarioArchiveActionComponent } from '../../features/scenarios/scenario-archive-action.component';
import { DeleteActionComponent } from './delete-action.component';
import { DeleteIconComponent } from './delete-icon.component';
import { DeletionService, DeletionKey, DeletionOptions } from './deletion.service';
import { By } from '@angular/platform-browser';
import { ProjectDeleteActionComponent } from '../../features/projects/project-delete-action.component';
import { HttpClient } from '@angular/common/http';
import { ScenarioWorkflowCardComponent } from '../../features/scenarios/scenario-workflow-card.component';
import { ScenarioWorkflowCenterComponent } from '../../features/scenarios/scenario-workflow-center.component';
import { ScenarioWorkflowCenterService } from '../../features/scenarios/scenario-workflow-center.service';
import { UI_TOAST_SCHEDULER, UiToastComponent, UiToastOutletComponent } from './ui-toast.component';
import { UiNotificationService, NOTIFICATION_DURATION, NotificationTone } from './ui-notification.service';
import { ExecutionHistoryStateService } from '../../features/execution-history/execution-history-state.service';
import { PersistedRobotScenarioService } from '../../core/services/persisted-robot-scenario.service';
import { JSDOM } from 'jsdom';
import { Component } from '@angular/core';
import { BehaviorSubject, Subject, VirtualTimeScheduler, of, Observable, throwError } from 'rxjs';
import { ActivatedRoute, convertToParamMap, Router, provideRouter } from '@angular/router';
import { AppComponent, TEST_PLATFORM_NAVIGATION } from '../../app.component';
import { ProjectsComponent } from '../../features/projects/projects.component';
import { ExecutionHistoryComponent } from '../../features/execution-history/execution-history.component';
import { TestEnvironment, TestProject } from '../../core/models/project.models';
import { TestProjectService } from '../../core/services/test-project.service';
import { ExecutionHistoryFilters, ExecutionHistoryPage, PersistedExecutionReport } from '../../core/models/robot-execution-history.models';
import { RobotExecutionHistoryService } from '../../core/services/robot-execution-history.service';
import { ProjectContextService } from '../../core/services/project-context.service';
import { TestBed } from '@angular/core/testing';
import { BrowserDynamicTestingModule, platformBrowserDynamicTesting } from '@angular/platform-browser-dynamic/testing';
import { StatusBadgeComponent } from './status-badge.component';
import { UiMessageComponent } from './ui-message.component';
import { UiStateComponent } from './ui-state.component';

const dom = new JSDOM('<!doctype html><html><head><base href="/"></head><body></body></html>', { url: 'http://edupilot.test/' });
for (const name of ['window', 'document', 'navigator', 'Node', 'Element', 'HTMLElement', 'HTMLInputElement', 'Event', 'Document', 'getComputedStyle'] as const)
  Object.defineProperty(globalThis, name, { configurable: true, value: dom.window[name] });
TestBed.initTestEnvironment(BrowserDynamicTestingModule, platformBrowserDynamicTesting());
const tests: { name: string; run: () => void | Promise<void> }[] = [];
function test(name: string, run: () => void | Promise<void>): void { tests.push({ name, run }); }
function assert(value: unknown, message: string): asserts value { if (!value) throw new Error(message); }
function equal(actual: unknown, expected: unknown, message: string): void { assert(Object.is(actual, expected), `${message}: ${String(actual)} != ${String(expected)}`); }

for (const [status, tone] of [['PASSED', 'success'], ['PUBLISHED', 'success'], ['FAILED', 'danger'], ['UNKNOWN', 'warning'], ['QUEUED', 'info'], ['DRAFT', 'warning'], ['CUSTOM_SERVER_STATUS', 'neutral']]) {
  test(`badge ${status} conserve le statut fourni`, () => {
    const fixture = TestBed.createComponent(StatusBadgeComponent);
    fixture.componentRef.setInput('status', status); fixture.detectChanges();
    const badge = fixture.nativeElement.querySelector('.ui-badge');
    equal(badge.textContent, status, 'aucun statut inventé'); equal(badge.getAttribute('data-tone'), tone, 'ton visuel'); fixture.destroy();
  });
}
for (const tone of ['info', 'warning', 'success', 'danger']) {
  test(`message ${tone} annonce son rôle accessible`, () => {
    const fixture = TestBed.createComponent(UiMessageComponent);
    fixture.componentRef.setInput('tone', tone); fixture.detectChanges();
    equal(fixture.nativeElement.querySelector('[role]').getAttribute('role'), tone === 'danger' ? 'alert' : 'status', 'erreur distincte de l’information'); fixture.destroy();
  });
}
for (const kind of ['loading', 'empty']) {
  test(`état ${kind} explicite sans résultat simulé`, () => {
    const fixture = TestBed.createComponent(UiStateComponent);
    fixture.componentRef.setInput('kind', kind); fixture.componentRef.setInput('title', 'Lecture serveur'); fixture.detectChanges();
    equal(fixture.nativeElement.querySelector('[aria-busy]').getAttribute('aria-busy'), String(kind === 'loading'), 'chargement déclaré');
    assert(!fixture.nativeElement.textContent.includes('PASSED'), 'aucun résultat artificiel'); fixture.destroy();
  });
}

@Component({ standalone: true, template: '<p>Page de test</p>' })
class UiTestPage {}
for (const path of ['/execution-history', '/scenario-library/s/versions/v']) {
  test(`navigation active et indisponibilité réelle : ${path}`, async () => {
    let loads = 0;
    TestBed.configureTestingModule({ imports: [AppComponent], providers: [
      provideRouter([{ path: 'execution-history', component: UiTestPage }, { path: 'scenario-library/:scenarioId/versions/:versionId', component: UiTestPage }]),
      { provide: ProjectContextService, useValue: { load: () => loads++, project$: new BehaviorSubject(undefined) } }
    ] });
    const fixture = TestBed.createComponent(AppComponent); fixture.detectChanges();
    TestBed.inject(UiNotificationService).show('success', 'Action précédente terminée'); fixture.detectChanges();
    await TestBed.inject(Router).navigateByUrl(path); fixture.detectChanges();
    equal(TestBed.inject(UiNotificationService).notices().length, 0, 'notification précédente nettoyée à la navigation');
    const root = fixture.nativeElement as HTMLElement;
    equal(loads, 1, 'chargement du contexte inchangé');
    equal(root.querySelector('.brand-mark')?.textContent, 'MBA', 'nouveau monogramme');
    equal(root.querySelector('.brand-mark')?.getAttribute('aria-hidden'), 'true', 'monogramme décoratif');
    equal(root.querySelector('.brand')?.getAttribute('aria-label'), 'Accueil MBA Pilote Tests', 'nom accessible du lien');
    assert(root.querySelector('.brand')?.textContent?.includes('Plateforme BA'), 'sous-titre conservé');
    equal(root.querySelectorAll('nav a').length, 4, 'quatre routes disponibles');
    equal(root.querySelectorAll('nav [aria-disabled=true]').length, 2, 'Campagnes et Modeler indisponibles');
    equal(root.querySelector('[aria-current=page]')?.textContent?.trim(), path.startsWith('/execution-history') ? 'Historique' : 'Scénarios', 'route active y compris sous-page');
    equal(root.querySelector('.skip-link')?.getAttribute('href'), '#main-content', 'accès clavier direct au contenu');
    fixture.destroy();
  });
}

const project: TestProject = { id: 'p', name: 'Projet URL', technicalKey: 'projet-url', description: null, applicationType: 'WEB', active: true, robotConfigured: true, projectRevision: 1, configurationVersion: 5 };
const otherProject = { ...project, id: 'other', name: 'Autre projet' };
test('initialisation URL à froid : sélection affichée, filtres conservés, aucun faux changement de projet', async () => {
  const projects = new Subject<TestProject[]>();
  const context = new ProjectContextService({ listProjects: () => projects } as unknown as TestProjectService);
  const reads: { projectId: string; filters: ExecutionHistoryFilters; response: Subject<ExecutionHistoryPage> }[] = [];
  const api = { history: (projectId: string, filters: ExecutionHistoryFilters) => {
    const response = new Subject<ExecutionHistoryPage>(); reads.push({ projectId, filters, response }); return response;
  } };
  TestBed.configureTestingModule({ imports: [ExecutionHistoryComponent], providers: [provideRouter([]),
    { provide: ActivatedRoute, useValue: { queryParamMap: new BehaviorSubject(convertToParamMap({ projectId: 'p', scenarioId: 's', versionId: 'v2' })) } },
    { provide: ProjectContextService, useValue: context }, { provide: RobotExecutionHistoryService, useValue: api },
    { provide: PersistedRobotScenarioService, useValue: { get: (p: string, id: string) => of({ id, projectId: p, businessName: 'Scénario serveur' }), version: (p: string, s: string, id: string) => of({ id, projectId: p, scenarioId: s, versionNumber: id === 'v2' ? 2 : 1 }) } },
    { provide: TestProjectService, useValue: { listEnvironments: () => of([]) } }
  ] });
  const fixture = TestBed.createComponent(ExecutionHistoryComponent); fixture.detectChanges();
  context.load(); projects.next([project, otherProject]); projects.complete(); fixture.detectChanges();
  await fixture.whenStable(); fixture.detectChanges();
  equal(context.project$.value?.id, 'p', 'le fallback du contexte ne remplace pas le projet URL');
  const select = fixture.nativeElement.querySelector('#history-project') as HTMLSelectElement;
  equal(select.value, 'p', 'projet affiché après arrivée des options');
  equal(reads.length, 1, 'une lecture initiale'); equal(reads[0].filters.scenarioId, 's', 'scénario URL'); equal(reads[0].filters.versionId, 'v2', 'version URL');
  equal(fixture.componentInstance.selectionNotice, '', 'pas de notification trompeuse à l’initialisation');
  fixture.componentInstance.toggleComparison('record-a', true);
  context.project$.next({ ...project }); fixture.detectChanges();
  equal(fixture.componentInstance.selectedIds.size, 1, 'réémission du même projet sans effacer la sélection');
  select.value = 'other'; select.dispatchEvent(new dom.window.Event('change', { bubbles: true })); fixture.detectChanges();
  await fixture.whenStable(); fixture.detectChanges();
  equal(select.value, 'other', 'vrai changement affiché'); equal(reads.length, 2, 'une lecture du nouveau projet');
  equal(reads[1].filters.versionId, undefined, 'aucun filtre de version hérité');
  equal(fixture.componentInstance.selectedIds.size, 0, 'sélection effacée lors du vrai changement');
  assert(fixture.componentInstance.selectionNotice.includes('changement de projet'), 'message réservé au vrai changement');
  reads[0].response.next({ content: [{ id: 'late' }] as ExecutionHistoryPage['content'], page: 0, size: 25, totalElements: 1, sort: 'queuedAt,desc' });
  equal(fixture.componentInstance.items.length, 0, 'réponse tardive de l’ancien projet ignorée');
  fixture.destroy();
});

test('la sélection explicite pendant le chargement de la liste prime sur le choix automatique', () => {
  const context = new ProjectContextService({ listProjects: () => of([project, otherProject]) } as unknown as TestProjectService);
  const subscription = context.projects$.subscribe(rows => { if (rows.length) context.selectProject(otherProject); });
  context.load(); equal(context.project$.value?.id, 'other', 'sélection explicite préservée'); subscription.unsubscribe();
});

test('Projets : aucun jeton navigateur lu ou transmis, ancien stockage effacé', () => {
  const descriptor = Object.getOwnPropertyDescriptor(globalThis, 'sessionStorage');
  const removed: string[] = []; let headers: any;
  Object.defineProperty(globalThis, 'sessionStorage', { configurable: true, value: {
    removeItem: (key: string) => removed.push(key),
    getItem: () => { throw new Error('lecture de secret interdite'); },
    setItem: () => { throw new Error('écriture de secret interdite'); }
  } });
  try {
    const api = new TestProjectService({ post: (_url: string, _body: unknown, options: any) => {
      headers = options.headers; return of(project);
    } } as unknown as HttpClient);
    equal(api.getAdminToken(), '', 'aucun secret fourni aux composants');
    api.createProject(project).subscribe();
    equal(headers.keys().length, 0, 'aucun header administratif envoyé');
    equal(removed.join(','), 'edupilot-admin-token', 'ancien jeton effacé sans lecture');
  } finally {
    if (descriptor) Object.defineProperty(globalThis, 'sessionStorage', descriptor);
    else delete (globalThis as Record<string, unknown>)['sessionStorage'];
  }
});

test('Projets : lecture seule au chargement et environnements isolés lors d’un changement rapide', () => {
  const a = new Subject<TestEnvironment[]>(), b = new Subject<TestEnvironment[]>(); let writes = 0;
  TestBed.configureTestingModule({ imports: [ProjectsComponent], providers: [
    { provide: DeletionService, useValue: { projectOptions: () => of({ name: 'Projet', token: 'test', allowed: false, blockers: ['Dépendance serveur'] }) } },
    { provide: ProjectContextService, useValue: { project$: new BehaviorSubject<TestProject | undefined>(undefined), refresh: () => {} } },
    { provide: TestProjectService, useValue: { getAdminToken: () => '', listTestEngines: () => of([{code:'ROBOT_FRAMEWORK',label:'Robot Framework'}]), listProjects: () => of([project, otherProject]),
      listEnvironments: (id: string) => id === 'p' ? a : b, updateProject: () => { writes++; return of(project); } } }
  ] });
  const fixture = TestBed.createComponent(ProjectsComponent); fixture.detectChanges();
  const component = fixture.componentInstance;
  equal(writes, 0, 'aucune sauvegarde au chargement');
  component.editProject(project); component.editProject(otherProject);
  const environment: TestEnvironment = { id: 'env-b', projectId: 'other', code: 'LOCAL', name: 'Serveur B', browserBaseUrl: 'http://example.test', runnerBaseUrl: 'http://example.test', active: true };
  b.next([environment]); b.complete(); a.next([{ ...environment, id: 'env-a', projectId: 'p' }]); a.complete();
  equal(component.selectedProject?.id, 'other', 'sélection courante'); equal(component.loadingEnvironments, false, 'lecture terminée');
  equal(component.environments[0]?.id, 'env-b', 'réponse tardive A ne remplace pas les environnements B');
  assert(!fixture.nativeElement.querySelector('details.admin-settings input[type=password]'), 'aucun secret technique demandé au navigateur'); fixture.destroy();
});

test('Projets : erreur de lecture explicite sans faux état vide positif', () => {
  const projects = new Subject<TestProject[]>();
  TestBed.configureTestingModule({ imports: [ProjectsComponent], providers: [
    { provide: DeletionService, useValue: { projectOptions: () => of({ name: 'Projet', token: 'test', allowed: false, blockers: ['Dépendance serveur'] }) } },
    { provide: ProjectContextService, useValue: { project$: new BehaviorSubject<TestProject | undefined>(undefined) } }, { provide: TestProjectService, useValue: { getAdminToken: () => '', listTestEngines: () => of([{code:'ROBOT_FRAMEWORK',label:'Robot Framework'}]), listProjects: () => projects } }
  ] });
  const fixture = TestBed.createComponent(ProjectsComponent); fixture.detectChanges(); projects.error(new Error('offline')); fixture.detectChanges();
  assert(fixture.nativeElement.querySelector('[role=alert]'), 'erreur visible');
  assert(!fixture.nativeElement.textContent.includes('Aucun projet enregistré'), 'échec non interprété comme liste vide'); fixture.destroy();
});


function projectsPage(rows: TestProject[] = [project, otherProject], overrides: Record<string, unknown> = {}, deletionApi?: { projectOptions: (id: string) => Observable<DeletionOptions> }) {
  const writes: { kind: string; projectId?: string; id?: string; payload: unknown }[] = [];
  let refreshes = 0;
  const api = {
    getAdminToken: () => '', listTestEngines: () => of([{code:'ROBOT_FRAMEWORK',label:'Robot Framework'}]), listProjects: () => of(rows), listEnvironments: () => of([]),
    createProject: (payload: unknown) => { writes.push({ kind: 'create', payload }); return of({ ...project, id: 'created' }); },
    updateProject: (projectId: string, payload: unknown) => { writes.push({ kind: 'update', projectId, payload }); return of({ ...project, projectRevision: 2 }); },
    createEnvironment: (projectId: string, payload: unknown) => { writes.push({ kind: 'environment-create', projectId, payload }); return of({}); },
    updateEnvironment: (projectId: string, id: string, payload: unknown) => { writes.push({ kind: 'environment-update', projectId, id, payload }); return of({}); },
    ...overrides
  };
  const context = new ProjectContextService(api as unknown as TestProjectService);
  context.refresh = () => { refreshes++; };
  TestBed.configureTestingModule({ imports: [ProjectsComponent], providers: [
    { provide: DeletionService, useValue: { projectOptions: () => of({ name: 'Projet', token: 'test', allowed: false, blockers: ['Dépendance serveur'] }) } },
    { provide: ProjectContextService, useValue: context }, { provide: TestProjectService, useValue: api }
  ] });
  if (deletionApi) TestBed.configureTestingModule({providers:[{provide:DeletionService,useValue:deletionApi}]});
  const fixture = TestBed.createComponent(ProjectsComponent); fixture.detectChanges();
  const root = fixture.nativeElement as HTMLElement, component = fixture.componentInstance;
  const click = (text: string, scope: Element = root) => {
    const button = Array.from(scope.querySelectorAll('button')).find(item => item.textContent?.trim() === text);
    assert(button, 'action disponible : '+text); button.click(); fixture.detectChanges();
  };
  return { fixture, root, component, context, writes, click, refreshes: () => refreshes };
}

test('Projets : synthèse réelle, consultation compacte et aucun choix automatique', () => {
  const h = projectsPage([project, { ...otherProject, active: false }]);
  equal(h.root.querySelector('h1')?.textContent, 'Mes projets de test', 'titre partagé compact');
  equal(h.root.querySelectorAll('.project-card').length, 2, 'deux cartes');
  equal(h.root.querySelector('.project-metrics')?.textContent?.replace(/\s+/g, ' ').trim(),
    'Projet de travailAucun projet sélectionnéAccessibles2Actifs1', 'projet et compteurs issus des données');
  equal(h.root.querySelector('details.project-filters')?.hasAttribute('open'), false, 'filtres repliés');
  equal(h.root.querySelector('.project-editor'), null, 'formulaire non imposé');
  equal(h.context.project$.value, undefined, 'lecture sans sélection implicite');
  equal(h.writes.length, 0, 'aucune écriture implicite');
  equal([...h.root.querySelectorAll('.project-card')[1].querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent?.trim() === 'Définir comme projet de travail')?.disabled, true, 'projet inactif non sélectionnable');
  h.fixture.destroy();
});

test('Projets : récapitulatif fusionné, sélection partagée et compteurs indépendants des filtres', async () => {
  const h = projectsPage([{ ...project, name: 'EduPilot 2' }, { ...otherProject, active: false }]);
  equal(h.root.querySelectorAll('.project-metrics').length, 1, 'un seul récapitulatif');
  equal(h.root.querySelectorAll('.project-metrics > div').length, 3, 'trois sections dans le même encadré');
  equal(h.root.querySelector('.work-project-summary strong')?.textContent, 'Aucun projet sélectionné', 'absence de sélection explicite');
  h.click('Définir comme projet de travail', h.root.querySelector('.project-card')!);
  equal(h.root.querySelector('.work-project-summary strong')?.textContent, 'EduPilot 2', 'projet sélectionné partagé');
  equal(h.root.querySelectorAll('.project-count strong')[0].textContent, '2', 'accessibles dynamiques');
  equal(h.root.querySelectorAll('.project-count strong')[1].textContent, '1', 'actifs dynamiques');
  const search = h.root.querySelector<HTMLInputElement>('input[type=search]')!;
  search.value = 'introuvable'; search.dispatchEvent(new dom.window.Event('input', { bubbles: true }));
  await h.fixture.whenStable(); h.fixture.detectChanges();
  equal(h.root.querySelectorAll('.project-card').length, 0, 'recherche appliquée');
  equal(h.root.querySelectorAll('.project-count strong')[0].textContent, '2', 'compteur accessible non recalculé depuis les résultats');
  equal(h.root.querySelectorAll('.project-count strong')[1].textContent, '1', 'compteur actif préservé');
  const controls = h.root.querySelector('.project-controls')!;
  assert(controls.querySelector('.project-metrics') && controls.querySelector('.project-filters') && controls.querySelector('.project-header-actions'), 'trois zones dans la même barre');
  h.click('Réinitialiser les filtres');
  h.click('Nouveau projet', controls);
  assert(h.root.querySelector('.project-editor'), 'création accessible depuis la barre');
  equal(h.root.querySelector('.work-project-summary strong')?.textContent, 'EduPilot 2', 'création sans changer la sélection');
  h.fixture.destroy();
});

test('Projets : recherche nom et description, accents, filtre actif et réinitialisation', async () => {
  const h = projectsPage([{ ...project, name: 'École' }, { ...otherProject, description: 'Parcours de paiement', active: false }]);
  const search = h.root.querySelector('input[type=search]') as HTMLInputElement;
  search.value = 'ecole'; search.dispatchEvent(new dom.window.Event('input', { bubbles: true }));
  await h.fixture.whenStable(); h.fixture.detectChanges();
  equal(h.root.querySelectorAll('.project-card').length, 1, 'nom sans accents');
  h.component.search = 'PAIEMENT'; h.fixture.detectChanges();
  equal(h.root.querySelector('.project-card h2')?.textContent, 'Autre projet', 'description et casse');
  h.component.statusFilter = 'active'; h.fixture.detectChanges();
  equal(h.root.querySelectorAll('.project-card').length, 0, 'critères combinés');
  assert(h.root.textContent?.includes('Aucun projet pour cette recherche'), 'vide de recherche distinct');
  assert(h.root.querySelector('summary')?.textContent?.includes('PAIEMENT'), 'résumé fidèle');
  h.click('Réinitialiser les filtres');
  equal(h.root.querySelectorAll('.project-card').length, 2, 'reset complet');
  h.fixture.destroy();
});

test('Projets : consulter et fermer ne changent pas le contexte, choix explicite partagé', () => {
  const h = projectsPage();
  const observed: (string | undefined)[] = [];
  const subscription = h.context.project$.subscribe(value => observed.push(value?.id));
  h.context.selectProject(otherProject); h.fixture.detectChanges();
  h.click('Consulter', h.root.querySelector('.project-card')!);
  equal(h.component.selectedProject?.id, project.id, 'détails du projet consulté');
  equal(h.context.project$.value?.id, otherProject.id, 'contexte conservé');
  equal(h.root.querySelector('.project-technical')?.hasAttribute('open'), false, 'technique repliée');
  assert(!h.root.querySelector('.project-card')?.textContent?.includes('Révision administrative'), 'pas de métadonnées techniques sur la carte');
  h.click('Définir comme projet de travail', h.root.querySelector('.project-details')!);
  equal(h.context.project$.value?.id, project.id, 'service existant mis à jour');
  equal(observed.join(','), ',other,p', 'propagation par observable partagé');
  assert(h.root.querySelector('.project-card.is-work-project .work-project-badge'), 'projet de travail visible');
  h.click('Fermer les détails');
  equal(h.component.selectedProject, undefined, 'détails fermés');
  equal(h.context.project$.value?.id, project.id, 'contexte préservé à la fermeture');
  equal(h.writes.length, 0, 'sélection et consultation sans écriture');
  subscription.unsubscribe(); h.fixture.destroy();
});

test('Projets : création et modification gardent la révision et les validations du formulaire', async () => {
  const h = projectsPage();
  h.click('Nouveau projet');
  equal(h.component.showProjectForm, true, 'création ouverte');
  assert(h.root.querySelector('input[name=technicalKey]')?.hasAttribute('required'), 'identifiant obligatoire');
  assert(h.root.querySelector('input[name=name]')?.hasAttribute('maxlength'), 'validation conservée');
  h.component.projectDraft = { testEngine: 'ROBOT_FRAMEWORK', technicalKey: 'nouveau', name: 'Nouveau projet', description: 'Description', applicationType: 'WEB', active: true, projectRevision: 1 };
  h.root.querySelector('form')!.dispatchEvent(new dom.window.Event('submit', { bubbles: true })); h.fixture.detectChanges();
  equal(h.writes[0].kind, 'create', 'API création existante');
  equal(h.context.project$.value?.id, 'created', 'création sélectionne le projet retourné par le serveur');
  h.component.editProject(project); h.fixture.detectChanges(); h.click('Modifier le projet');
  await h.fixture.whenStable(); h.fixture.detectChanges();
  equal(h.root.querySelector<HTMLInputElement>('input[name=technicalKey]')?.disabled, true, 'clé immuable');
  h.component.projectDraft.name = 'Projet renommé'; h.component.saveProject(); h.fixture.detectChanges();
  equal(h.writes[1].kind, 'update', 'API modification existante');
  equal(h.writes[1].projectId, project.id, 'bon périmètre projet');
  equal((h.writes[1].payload as TestProject).projectRevision, 1, 'révision optimiste inchangée dans la requête');
  equal(project.name, 'Projet URL', 'données source non mutées');
  equal(TestBed.inject(UiNotificationService).notices()[0]?.message, 'Projet enregistré.', 'succès notifié');
  equal(h.refreshes(), 2, 'rafraîchissement existant conservé');
  h.fixture.destroy();
});

test('Projets : refus de sauvegarde explicite, brouillon conservé et aucun succès inventé', () => {
  const response = new Subject<TestProject>();
  const h = projectsPage([project], { updateProject: () => response });
  h.component.editProject(project); h.component.startEditing();
  h.component.projectDraft.name = 'Brouillon non sauvegardé'; h.component.saveProject();
  response.error({ status: 409, error: { message: 'Révision obsolète', field: 'projectRevision' } }); h.fixture.detectChanges();
  assert(h.root.querySelector('[role=alert]')?.textContent?.includes('Révision obsolète (projectRevision)'), 'conflit serveur conservé');
  equal(h.component.projectDraft.name, 'Brouillon non sauvegardé', 'brouillon non perdu');
  equal(TestBed.inject(UiNotificationService).notices().length, 0, 'pas de faux succès');
  equal(h.component.saving, false, 'formulaire utilisable après échec');
  h.fixture.destroy();
});

test('Projets : environnements créés et modifiés uniquement dans le projet consulté', () => {
  const environment: TestEnvironment = { id: 'env', projectId: 'p', code: 'LOCAL', name: 'Recette', browserBaseUrl: 'http://example.test', runnerBaseUrl: 'http://runner.test', active: true };
  const h = projectsPage([project], { listEnvironments: () => of([environment]) });
  h.component.editProject(project); h.fixture.detectChanges();
  equal(h.root.querySelector('.environment-item details')?.hasAttribute('open'), false, 'URLs techniques repliées');
  h.click('Nouveau', h.root.querySelector('.project-details')!);
  h.component.environmentDraft = { ...environment }; h.component.saveEnvironment();
  equal(h.writes[0].kind, 'environment-create', 'création conservée');
  h.component.editEnvironment(environment); h.component.environmentDraft.name = 'Recette renommée'; h.component.saveEnvironment();
  equal(h.writes[1].kind, 'environment-update', 'modification conservée');
  equal(h.writes[1].projectId, 'p', 'bon projet'); equal(h.writes[1].id, 'env', 'bon environnement');
  equal(environment.name, 'Recette', 'source non mutée'); equal(h.context.project$.value, undefined, 'pas de changement de contexte');
  h.fixture.destroy();
});

test('Projets : réponse de sauvegarde tardive ne rouvre pas les détails fermés', () => {
  const saved = new Subject<unknown>();
  const h = projectsPage([project], { createEnvironment: () => saved });
  h.component.editProject(project); h.component.newEnvironment(); h.component.environmentDraft.runnerBaseUrl = 'https://target.example.test'; h.component.saveEnvironment(); h.component.closeDetails();
  saved.next({}); saved.complete(); h.fixture.detectChanges();
  equal(h.component.selectedProject, undefined, 'pas de réouverture');
  equal(h.component.environments.length, 0, 'pas de réinjection');
  equal(h.context.project$.value, undefined, 'contexte indépendant');
  h.fixture.destroy();
});

test('Projets : liste vide et chargement distincts, contrôles clavier natifs', () => {
  const response = new Subject<TestProject[]>();
  const h = projectsPage([], { listProjects: () => response });
  assert(h.root.querySelector('[aria-busy=true]'), 'chargement annoncé');
  assert(!h.root.textContent?.includes('Aucun projet enregistré'), 'pas de vide prématuré');
  response.next([]); response.complete(); h.fixture.detectChanges();
  assert(h.root.textContent?.includes('Aucun projet enregistré'), 'vrai vide explicite');
  assert(h.root.querySelector('details.project-filters > summary'), 'repli natif accessible clavier');
  const create = Array.from(h.root.querySelectorAll('button')).find(button => button.textContent === 'Nouveau projet')!;
  document.body.appendChild(h.root); create.focus(); equal(document.activeElement, create, 'bouton accessible au focus clavier');
  h.fixture.destroy();
});


for (const [name, key] of [
  ['Mon Projet de Test', 'mon-projet-de-test'],
  ['Application RH', 'application-rh'],
  ['Tests SIEF 2026', 'tests-sief-2026'],
  ['Gestion des élèves', 'gestion-des-eleves'],
  ['Projet École Genève', 'projet-ecole-geneve'],
  ['  ÉCOLE___ / ---  Genève!!!  ', 'ecole-geneve'],
  ['Projet E\u0301cole ＲＨ', 'projet-ecole-rh'],
  ['Projet '.repeat(12), 'projet-'.repeat(7) + 'p'],
  ['a'.repeat(49) + ' -- suite', 'a'.repeat(49)]
]) {
  test('Projets : génération normalisée depuis '+JSON.stringify(name), () => {
    const h = projectsPage();
    h.component.newProject(); h.component.onProjectNameChange(name);
    equal(h.component.projectDraft.technicalKey, key, 'clé générée');
    assert(/^[a-z][a-z0-9-]{1,49}$/.test(h.component.projectDraft.technicalKey), 'contrat backend respecté');
    equal(h.component.technicalKeyError, '', 'clé valide');
    h.fixture.destroy();
  });
}

test('Projets : nom saisi dans le formulaire génère la clé dans les options repliées', async () => {
  const h = projectsPage(); h.click('Nouveau projet');
  await h.fixture.whenStable(); h.fixture.detectChanges();
  const name = h.root.querySelector<HTMLInputElement>('input[name=name]')!;
  name.value = 'Projet École Genève'; name.dispatchEvent(new dom.window.Event('input', { bubbles: true }));
  await h.fixture.whenStable(); h.fixture.detectChanges();
  await h.fixture.whenStable(); h.fixture.detectChanges();
  equal(h.root.querySelector<HTMLInputElement>('input[name=technicalKey]')?.value, 'projet-ecole-geneve', 'champ généré par événement nom');
  equal(h.root.querySelector('details.project-options')?.hasAttribute('open'), false, 'technique cachée initialement');
  h.fixture.destroy();
});

test('Projets : clé personnalisée préservée, régénération explicite et retour au mode automatique', async () => {
  const h = projectsPage(); h.click('Nouveau projet');
  h.component.onProjectNameChange('École initiale'); h.fixture.detectChanges();
  await h.fixture.whenStable(); h.fixture.detectChanges();
  const input = h.root.querySelector<HTMLInputElement>('input[name=technicalKey]')!;
  input.value = 'ma-cle-metier'; input.dispatchEvent(new dom.window.Event('input', { bubbles: true }));
  await h.fixture.whenStable();
  h.component.onProjectNameChange('École renommée'); h.fixture.detectChanges();
  equal(h.component.projectDraft.technicalKey, 'ma-cle-metier', 'personnalisation prioritaire');
  h.click('Régénérer à partir du nom');
  equal(h.component.projectDraft.technicalKey, 'ecole-renommee', 'régénération explicite');
  h.component.onProjectNameChange('École suivante');
  equal(h.component.projectDraft.technicalKey, 'ecole-suivante', 'mode automatique restauré');
  h.component.newProject(); h.component.onProjectNameChange('Autre projet');
  equal(h.component.projectDraft.technicalKey, 'autre-projet', 'état réinitialisé pour une nouvelle création');
  h.fixture.destroy();
});

test('Projets : noms sans clé valide refusés localement, sans suffixe ni requête REST', () => {
  const h = projectsPage();
  for (const name of ['', '  ', '🚀 !!!', '123', '1 projet', 'A', '中文']) {
    h.component.newProject(); h.component.onProjectNameChange(name);
    equal(h.component.projectDraft.technicalKey, '', 'aucune clé invalide générée');
    h.component.saveProject(); h.fixture.detectChanges();
    assert(h.component.technicalKeyError.includes('2 à 50'), 'format expliqué');
    assert(h.root.querySelector('details.project-options')?.hasAttribute('open'), 'correction accessible');
  }
  equal(h.writes.length, 0, 'aucune requête invalide');
  h.fixture.destroy();
});

test('Projets : validation manuelle stricte avant REST, correction possible', () => {
  const h = projectsPage(); h.component.newProject(); h.component.onProjectNameChange('Projet valide');
  for (const value of ['', 'A', 'MAJUSCULES', '1projet', 'projet_test', 'a'.repeat(51)]) {
    h.component.onTechnicalKeyChange(value); h.component.saveProject();
    assert(h.component.technicalKeyError, 'clé invalide expliquée');
  }
  equal(h.writes.length, 0, 'validations bloquent le REST');
  h.component.onTechnicalKeyChange('projet-personnalise'); h.component.saveProject();
  equal(h.writes.length, 1, 'correction acceptée');
  equal((h.writes[0].payload as TestProject).technicalKey, 'projet-personnalise', 'personnalisation transmise');
  h.fixture.destroy();
});

test('Projets : renommage et régénération gardent la clé immuable du projet existant', async () => {
  const h = projectsPage();
  h.component.editProject(project); h.component.startEditing(); h.component.onProjectNameChange('Autre nom');
  h.component.regenerateTechnicalKey(); h.component.onTechnicalKeyChange('interdit');
  h.fixture.detectChanges(); await h.fixture.whenStable(); h.fixture.detectChanges();
  equal(h.component.projectDraft.technicalKey, project.technicalKey, 'clé historique inchangée');
  equal(h.root.querySelector<HTMLInputElement>('input[name=technicalKey]')?.disabled, true, 'champ en lecture seule');
  assert(!Array.from(h.root.querySelectorAll('button')).some(button => button.textContent?.includes('Régénérer')), 'action absente en modification');
  h.component.saveProject();
  equal((h.writes[0].payload as TestProject).technicalKey, project.technicalKey, 'clé conservée dans la requête');
  h.fixture.destroy();
});

test('Projets : création sélectionne le nouveau projet et conserve les autres projets', () => {
  const created = { ...otherProject, id: 'created', robotConfigured: true };
  const response = new Subject<TestProject>();
  const h = projectsPage([project, created], { createProject: () => response });
  h.context.selectProject(project);
  h.component.newProject(); h.component.onProjectNameChange('Nouveau projet'); h.component.saveProject();
  equal(h.context.project$.value?.id, project.id, 'ancien contexte pendant création');
  response.next(created); response.complete(); h.fixture.detectChanges();
  equal(h.context.project$.value?.id, created.id, 'nouveau projet sélectionné');
  equal(h.component.projects.length, 2, 'projet historique conservé');
  h.fixture.destroy();
});

test('Projets : erreur 409 de création ne change pas le projet de travail', () => {
  const response = new Subject<TestProject>();
  const h = projectsPage([project], { createProject: () => response });
  h.context.selectProject(project);
  h.component.newProject(); h.component.onProjectNameChange('Nouveau projet'); h.component.saveProject();
  response.error({ status: 409, error: { code: 'PROJECT_TECHNICAL_KEY_CONFLICT', message: 'Identifiant technique déjà utilisé' } });
  h.fixture.detectChanges();
  equal(h.context.project$.value?.id, project.id, 'sélection inchangée après refus serveur');
  assert(h.component.message.includes('déjà utilisé'), 'diagnostic serveur conservé');
  h.fixture.destroy();
});

test('Projets : doublon serveur explicite, options ouvertes et personnalisation sans suffixe', () => {
  const response = new Subject<TestProject>();
  const h = projectsPage([], { createProject: () => response });
  h.component.newProject(); h.component.onProjectNameChange('Projet École'); h.component.saveProject();
  response.error({ status: 409, error: { code: 'PROJECT_TECHNICAL_KEY_CONFLICT', message: 'Identifiant technique déjà utilisé' } });
  h.fixture.detectChanges();
  assert(h.root.querySelector('[role=alert]')?.textContent?.includes('déjà utilisé'), 'doublon compris');
  assert(h.root.querySelector('details.project-options')?.hasAttribute('open'), 'options ouvertes pour correction');
  equal(h.component.projectDraft.technicalKey, 'projet-ecole', 'aucun suffixe inventé');
  h.component.onTechnicalKeyChange('autre-cle'); h.component.onProjectNameChange('Autre nom');
  equal(h.component.projectDraft.technicalKey, 'autre-cle', 'correction personnalisée conservée');
  equal(h.component.saving, false, 'nouvel essai possible');
  h.fixture.destroy();
});

test('Projets : recherche regroupée, repli sans perte et résumé des critères réels', async () => {
  const h = projectsPage([project, { ...otherProject, active: false }]);
  await h.fixture.whenStable(); h.fixture.detectChanges();
  const filters = h.root.querySelector<HTMLDetailsElement>('details.project-filters')!;
  const search = filters.querySelector<HTMLInputElement>('input[type=search]')!;
  equal(h.root.querySelectorAll('input[type=search]').length, 1, 'aucun bloc de recherche séparé');
  equal(filters.open, false, 'repli initial'); filters.open = true;
  search.value = 'Projet URL'; search.dispatchEvent(new dom.window.Event('input', { bubbles: true }));
  await h.fixture.whenStable(); h.fixture.detectChanges();
  h.component.statusFilter = 'active'; filters.open = false; h.fixture.detectChanges();
  equal(h.root.querySelectorAll('.project-card').length, 1, 'filtrage maintenu en mode fermé');
  assert(filters.querySelector('summary')?.textContent?.includes('Recherche : Projet URL · Statut : Actif'), 'résumé fermé fidèle');
  filters.open = true; h.fixture.detectChanges();
  equal(search.value, 'Projet URL', 'recherche conservée à la réouverture');
  equal(h.component.statusFilter, 'active', 'statut conservé');
  h.click('Réinitialiser les filtres'); h.fixture.detectChanges();
  equal(h.component.search, '', 'recherche effacée'); equal(h.component.statusFilter, 'all', 'statut effacé');
  assert(filters.querySelector('summary')?.textContent?.includes('Aucun filtre supplémentaire'), 'résumé réinitialisé');
  equal(h.root.querySelectorAll('.project-card').length, 2, 'résultats réinitialisés');
  h.fixture.destroy();
});


function historyPage(params: Record<string, string> = {}, state = new ExecutionHistoryStateService(), initialProject: TestProject | null = project) {
  const project$ = new BehaviorSubject<TestProject | undefined>(initialProject ?? undefined);
  const context = { project$, projects$: new BehaviorSubject([project, otherProject]), selectProject: (value: TestProject | undefined) => project$.next(value) };
  const query = new BehaviorSubject(convertToParamMap(params));
  const reads: { projectId: string; filters: ExecutionHistoryFilters; response: Subject<ExecutionHistoryPage> }[] = [];
  const names: { projectId: string; scenarioId: string; response: Subject<{ id: string; projectId: string; businessName: string }> }[] = [];
  const versions: { projectId: string; scenarioId: string; versionId: string; response: Subject<{ id: string; projectId: string; scenarioId: string; versionNumber: number }> }[] = [];
  const environments = new Subject<TestEnvironment[]>();
  const navigations: unknown[] = [];
  const router = { navigate: (_: unknown, options: unknown) => { navigations.push(options); return Promise.resolve(true); },
    events: new Subject(), createUrlTree: () => null, serializeUrl: () => '' };
  TestBed.configureTestingModule({ imports: [ExecutionHistoryComponent], providers: [provideRouter([]),
    { provide: ExecutionHistoryStateService, useValue: state },
    { provide: ActivatedRoute, useValue: { queryParamMap: query } }, { provide: Router, useValue: router },
    { provide: ProjectContextService, useValue: context },
    { provide: RobotExecutionHistoryService, useValue: { history: (projectId: string, filters: ExecutionHistoryFilters) => {
      const response = new Subject<ExecutionHistoryPage>(); reads.push({ projectId, filters, response }); return response;
    }, reports: () => of([]) } },
    { provide: PersistedRobotScenarioService, useValue: {
      get: (projectId: string, scenarioId: string) => { const response = new Subject<{ id: string; projectId: string; businessName: string }>(); names.push({ projectId, scenarioId, response }); return response; },
      version: (projectId: string, scenarioId: string, versionId: string) => { const response = new Subject<{ id: string; projectId: string; scenarioId: string; versionNumber: number }>(); versions.push({ projectId, scenarioId, versionId, response }); return response; }
    } }, { provide: TestProjectService, useValue: { listEnvironments: () => environments } }
  ] });
  const fixture = TestBed.createComponent(ExecutionHistoryComponent); fixture.detectChanges();
  const root = fixture.nativeElement as HTMLElement, component = fixture.componentInstance;
  const summary = () => root.querySelector('.filter-summary')!.textContent!;
  const result = (index: number, id: string, status = 'PASSED') => {
    const read = reads[index];
    read.response.next({ content: [{ id, projectId: read.projectId, scenarioVersionId: read.filters.versionId ?? 'any', status } as ExecutionHistoryPage['content'][number]],
      page: 0, size: 25, totalElements: 1, sort: 'queuedAt,desc' }); fixture.detectChanges();
  };
  const labels = (index: number, versionNumber: number) => {
    const name = names[index], version = versions[index];
    name.response.next({ id: name.scenarioId, projectId: name.projectId, businessName: 'Contrôle des cours réel' });
    version.response.next({ id: version.versionId, projectId: version.projectId, scenarioId: version.scenarioId, versionNumber }); fixture.detectChanges();
  };
  return { fixture, root, component, context, query, reads, names, versions, environments, summary, labels, result, navigations };
}

test('historique direct : premier projet de travail sans filtre projet actif ni vue globale simulée', () => {
  const h = historyPage({}, new ExecutionHistoryStateService(), null);
  equal(h.root.querySelector('details')?.open, false, 'fermée par défaut');
  equal(h.component.project?.id, project.id, 'premier projet accessible choisi');
  equal(h.context.project$.value?.id, project.id, 'contexte partagé mis à jour');
  equal(h.component.projectFilterActive, false, 'contexte automatique distinct du filtre explicite');
  equal(h.reads.length, 1, 'une lecture bornée au premier projet');
  equal(h.reads[0].projectId, project.id, 'pas de requête globale');
  assert(h.summary().includes('Contexte de travail') && h.summary().includes('Aucun filtre supplémentaire'), 'résumé fidèle');
  assert(TestBed.inject(UiNotificationService).notices()[0]?.message.includes('globale multi-projets n’est pas disponible'), 'limite API notifiée');
  assert(h.root.querySelector('#history-results-title'), 'section résultats indépendante'); h.fixture.destroy();
});

for (const number of [1, 2]) test(`historique V${number} : résumé serveur sans UUID, résultats visibles cartouche fermée`, () => {
  const scenarioId = '573d0e0a-248c-4f66-bf9f-edbf86292302', versionId = number === 1 ? '0ceddf1c-18ea-4f4f-a242-1000fb3111e1' : 'a3c307ec-c6fd-4374-a370-740d6e698340';
  const h = historyPage({ projectId: project.id, scenarioId, versionId });
  equal(h.reads.length, 1, 'une lecture initiale'); equal(h.reads[0].filters.versionId, versionId, 'version exacte');
  h.labels(0, number); h.result(0, `execution-${number}`);
  assert(h.summary().includes('Projet URL') && h.summary().includes('Contrôle des cours réel') && h.summary().includes(`V${number}`), 'libellés réels');
  assert(!h.summary().includes(versionId) && !h.summary().includes(scenarioId), 'aucun UUID complet dans le résumé');
  equal(h.component.selectionNotice, '', 'pas de faux changement initial');
  equal(h.root.querySelector('details')?.open, false, 'reste fermée');
  assert(h.root.querySelector('tbody tr'), 'résultats rendus hors du details');
  assert(!h.root.querySelector('details table'), 'tableau indépendant'); h.fixture.destroy();
});

test('filtres : ouverture native, application, focus et résumé des seuls critères appliqués', () => {
  const h = historyPage({ projectId: project.id });
  document.body.appendChild(h.root);
  const details = h.root.querySelector('details')!;
  details.open = true; details.dispatchEvent(new dom.window.Event('toggle')); h.fixture.detectChanges();
  equal(h.component.filtersOpen, true, 'état ouvert synchronisé');
  h.component.filters.status = 'UNKNOWN'; h.component.filters.environmentId = 'env';
  h.component.filters.from = '2026-10-29T10:00'; h.component.filters.to = '2026-10-30T10:00'; h.component.filters.sort = 'finishedAt,desc';
  h.fixture.detectChanges(); assert(!h.summary().includes('UNKNOWN'), 'saisie non encore appliquée');
  h.root.querySelector('form')!.dispatchEvent(new dom.window.Event('submit', { bubbles: true, cancelable: true })); h.fixture.detectChanges();
  h.environments.next([{ id: 'env', projectId: project.id, name: 'Validation réelle' } as TestEnvironment]); h.fixture.detectChanges();
  equal(details.open, false, 'application referme'); equal(document.activeElement, h.root.querySelector('summary'), 'focus revenu au déclencheur visible');
  equal(h.reads.length, 2, 'une seule lecture supplémentaire'); equal(h.reads[1].filters.status, 'UNKNOWN', 'UNKNOWN conservé');
  equal(h.reads[1].filters.from, new Date('2026-10-29T10:00').toISOString(), 'date sérialisée selon contrat');
  assert(h.summary().includes('UNKNOWN') && h.summary().includes('Validation réelle') && h.summary().includes('Fin récente') && h.summary().includes('oct.'), 'résumé horizontal de tous les critères');
  h.component.filters.status = 'FAILED'; h.component.load(1);
  equal(h.reads[2].filters.status, 'UNKNOWN', 'pagination conserve les critères appliqués');
  h.fixture.destroy(); h.root.remove();
});

test('réinitialisation : filtres et URL effacés, contexte et portée API préservés', () => {
  const h = historyPage({ projectId: project.id, scenarioId: 's', versionId: 'v1' });
  h.component.toggleComparison('old', true); h.component.resetFilters(); h.fixture.detectChanges();
  equal(h.component.project?.id, project.id, 'contexte local conservé'); equal(h.component.projectFilterActive, false, 'filtre explicite effacé'); equal(h.context.project$.value?.id, project.id, 'contexte global préservé');
  equal(h.component.filters.scenarioId, undefined, 'scénario effacé'); equal(h.component.filters.versionId, undefined, 'version effacée');
  equal(h.component.selectedIds.size, 0, 'comparaison effacée'); assert(h.summary().includes('Contexte de travail') && h.summary().includes('Aucun filtre supplémentaire'), 'résumé des filtres effacés et de la portée');
  equal(h.reads.length, 2, 'nouvelle lecture limitée au contexte'); h.result(0, 'late'); h.labels(0, 1);
  equal(h.component.items.length, 0, 'résultats tardifs ignorés');
  const last = h.navigations.at(-1) as { queryParams: Record<string, unknown> };
  equal(last.queryParams['versionId'], null, 'URL nettoyée'); h.fixture.destroy();
});

test('V1 vers V2 : résultats et libellés tardifs V1 ne contaminent pas V2', () => {
  const h = historyPage({ projectId: project.id, scenarioId: 's', versionId: 'v1' });
  h.query.next(convertToParamMap({ projectId: project.id, scenarioId: 's', versionId: 'v2' }));
  equal(h.reads.length, 2, 'nouvelle lecture V2'); equal(h.reads[1].filters.versionId, 'v2', 'filtrage conservé');
  h.labels(1, 2); h.result(1, 'new-v2', 'UNKNOWN'); h.labels(0, 1); h.result(0, 'late-v1');
  equal(h.component.items[0]?.id, 'new-v2', 'résultat V2 conservé'); assert(h.summary().includes('V2') && !h.summary().includes('V1'), 'résumé V2 conservé');
  assert(h.root.textContent?.includes('UNKNOWN'), 'statut réel visible'); h.fixture.destroy();
});

test('changement de scénario ou projet : invalidation des critères dépendants et anciennes réponses', () => {
  const h = historyPage({ projectId: project.id, scenarioId: 's', versionId: 'v1' });
  h.component.filters.scenarioId = 's2'; h.component.filters.versionId = undefined; h.component.applyFilters();
  equal(h.reads[1].filters.scenarioId, 's2', 'nouveau scénario'); equal(h.reads[1].filters.versionId, undefined, 'ancienne version retirée');
  h.names[1].response.next({ id: 's2', projectId: project.id, businessName: 'Scénario suivant' }); h.fixture.detectChanges();
  h.labels(0, 1); assert(h.summary().includes('Scénario suivant') && !h.summary().includes('V1'), 'ancien libellé rejeté');
  h.component.changeProject(otherProject.id); h.fixture.detectChanges();
  equal(h.reads[2].projectId, otherProject.id, 'nouveau projet borné');
  equal(h.reads[2].filters.scenarioId, undefined, 'scénario dépendant effacé'); equal(h.reads[2].filters.versionId, undefined, 'version dépendante effacée');
  h.result(1, 'late-s2'); equal(h.component.items.length, 0, 'ancien scénario non affiché');
  assert(h.component.selectionNotice.includes('changement de projet'), 'vrai changement seulement'); h.fixture.destroy();
});

test('libellés refusés ou incohérents : indisponibilité visible, sans UUID ni faux résultat positif', () => {
  const h = historyPage({ projectId: project.id, scenarioId: 's', versionId: 'v1' });
  h.names[0].response.error(new Error('403'));
  h.versions[0].response.next({ id: 'v1', projectId: 'other', scenarioId: 's', versionNumber: 99 });
  h.reads[0].response.error(new Error('offline')); h.fixture.detectChanges();
  assert(h.summary().includes('Libellé indisponible') && !h.summary().includes('V99'), 'preuve de contexte contrôlée');
  assert(h.root.querySelector('[role=alert]'), 'erreur de résultats non masquée'); h.fixture.destroy();
});

test('dates invalides : erreur explicite sans lecture ni fermeture de la cartouche', () => {
  const h = historyPage({ projectId: project.id }); h.component.filtersOpen = true;
  h.component.filters.from = '2026-10-30T10:00'; h.component.filters.to = '2026-10-29T10:00';
  h.component.applyFilters(); h.fixture.detectChanges();
  equal(h.reads.length, 1, 'aucun appel invalide'); equal(h.component.filtersOpen, true, 'correction possible dans la cartouche ouverte');
  assert(h.root.querySelector('[role=alert]'), 'erreur accessible'); h.fixture.destroy();
});


test('retour depuis une autre page Angular : projet explicite et filtres appliqués restaurés une seule fois', () => {
  const h = historyPage(); h.component.changeProject(otherProject.id);
  h.component.filters.status = 'FAILED'; h.component.filters.scenarioId = 'business-s'; h.component.filters.versionId = 'v2';
  h.component.applyFilters(); h.fixture.destroy();
  h.query.next(convertToParamMap({}));
  const before = h.reads.length;
  const returned = TestBed.createComponent(ExecutionHistoryComponent); returned.detectChanges();
  equal(returned.componentInstance.project?.id, otherProject.id, 'choix conservé dans le service partagé');
  equal(returned.componentInstance.appliedFilters.status, 'FAILED', 'statut restauré');
  equal(returned.componentInstance.appliedFilters.versionId, 'v2', 'version restaurée pour le bon projet');
  equal(returned.componentInstance.projectFilterActive, true, 'filtre explicite restauré');
  equal(h.reads.length, before + 1, 'une seule lecture à la restauration');
  equal(h.reads.at(-1)?.projectId, otherProject.id, 'requête dans le projet mémorisé');
  equal(returned.nativeElement.querySelector('details').open, false, 'cartouche toujours fermée au retour'); returned.destroy();
});

for (const number of [1, 2]) test(`URL V${number} prioritaire sur un autre projet et ses filtres mémorisés`, () => {
  const state = new ExecutionHistoryStateService();
  state.remember({ projectId: otherProject.id, projectFilterActive: true, filters: { scenarioId: 'other-s', versionId: 'other-v', status: 'FAILED' } });
  const h = historyPage({ projectId: project.id, scenarioId: 's', versionId: `v${number}` }, state, otherProject);
  equal(h.component.project?.id, project.id, 'projet URL prioritaire'); equal(h.reads.length, 1, 'aucune lecture du contexte mémorisé');
  equal(h.reads[0].filters.versionId, `v${number}`, 'version URL'); equal(h.reads[0].filters.status, undefined, 'pas de filtre hérité');
  equal(h.component.selectionNotice, '', 'pas de faux changement à l’initialisation');
  h.labels(0, number); assert(h.summary().includes(`V${number}`), 'libellé de la bonne version'); h.fixture.destroy();
});

test('filtre mémorisé dans un ancien projet : non réutilisé dans le nouveau contexte partagé', () => {
  const state = new ExecutionHistoryStateService();
  state.remember({ projectId: project.id, projectFilterActive: true, filters: { scenarioId: 's', versionId: 'v1' } });
  const h = historyPage({}, state, otherProject);
  equal(h.component.project?.id, otherProject.id, 'projet de navigation courant conservé');
  equal(h.reads[0].filters.scenarioId, undefined, 'scénario ancien non réutilisé'); equal(h.reads[0].filters.versionId, undefined, 'version ancienne non réutilisée');
  h.fixture.destroy();
});

test('rafraîchissement des projets : une sélection explicite accessible survit à la nouvelle liste', () => {
  const responses: Subject<TestProject[]>[] = [];
  const context = new ProjectContextService({ listProjects: () => { const response = new Subject<TestProject[]>(); responses.push(response); return response; } } as unknown as TestProjectService);
  context.selectProject(otherProject); context.load(); responses[0].next([project, otherProject]);
  equal(context.project$.value?.id, otherProject.id, 'pas d’écrasement par le fallback multi-projets');
  context.refresh(); responses[1].next([project]);
  equal(context.project$.value?.id, project.id, 'ancienne sélection devenue inaccessible non conservée');
});

test('repli des filtres : aucun effacement de session ni rechargement', () => {
  const state = new ExecutionHistoryStateService(); const h = historyPage({ projectId: project.id }, state);
  const details = h.root.querySelector('details')!;
  for (const open of [true, false, true]) { details.open = open; details.dispatchEvent(new dom.window.Event('toggle')); h.fixture.detectChanges(); }
  equal(h.reads.length, 1, 'aucun chargement au repli'); equal(state.restore(project.id)?.projectId, project.id, 'contexte conservé');
  h.fixture.destroy();
});

test('actions Historique : lignes PASSED/UNKNOWN, navigation et métadonnées indépendantes', async () => {
  const reads = new Subject<ExecutionHistoryPage>();
  const metadataReads: string[] = [];
  const context = { project$: new BehaviorSubject<TestProject | undefined>(project), projects$: new BehaviorSubject([project]), selectProject: () => {} };
  TestBed.configureTestingModule({ imports: [ExecutionHistoryComponent], providers: [
    provideRouter([{ path: 'execution-history/:executionId', component: UiTestPage }]),
    { provide: ActivatedRoute, useValue: { queryParamMap: new BehaviorSubject(convertToParamMap({ projectId: project.id })) } },
    { provide: ProjectContextService, useValue: context },
    { provide: PersistedRobotScenarioService, useValue: {} }, { provide: TestProjectService, useValue: {} },
    { provide: RobotExecutionHistoryService, useValue: { history: () => reads,
      reports: (projectId: string, id: string) => { equal(projectId, project.id, 'métadonnées dans le projet de la ligne'); metadataReads.push(id);
        return of([{ id: 'report-'+id, executionId: id, reportType: 'OUTPUT_XML', byteSize: 10, fileReference: id+'.xml' }]); }
    } }
  ] });
  const fixture = TestBed.createComponent(ExecutionHistoryComponent); fixture.detectChanges();
  reads.next({ content: [
    { id: 'passed-row', projectId: project.id, scenarioVersionId: 'v1', status: 'PASSED', exitCode: 0 },
    { id: 'unknown-row', projectId: project.id, scenarioVersionId: 'v2', status: 'UNKNOWN', exitCode: null }
  ] as ExecutionHistoryPage['content'], page: 0, size: 25, totalElements: 2, sort: 'queuedAt,desc' }); fixture.detectChanges();
  const root = fixture.nativeElement as HTMLElement;
  equal(root.querySelector('thead th:last-child')?.textContent, 'Actions', 'colonne nommée');
  const rows = [...root.querySelectorAll('tbody tr')]; equal(rows.length, 2, 'deux lignes');
  const count = () => root.querySelector('.results-heading .results-count')?.textContent?.trim();
  const compare = [...root.querySelectorAll('button')].find(button => button.textContent?.trim() === 'Comparer les exécutions')!;
  equal(count(), '2 exécution(s) · 0 sélectionnée(s) pour comparaison', 'compteurs initiaux dans l’en-tête');
  const checkboxes = rows.map(row => row.querySelector('input[type=checkbox]') as HTMLInputElement);
  for (const [index, checkbox] of checkboxes.entries()) {
    checkbox.checked = true; checkbox.dispatchEvent(new dom.window.Event('change', { bubbles: true })); fixture.detectChanges();
    equal(count(), `2 exécution(s) · ${index + 1} sélectionnée(s) pour comparaison`, 'compteur dynamique après sélection');
    equal(compare.disabled, index !== 1, 'comparaison activée uniquement avec deux sélections');
  }
  for (const checkbox of checkboxes) { checkbox.checked = false; checkbox.dispatchEvent(new dom.window.Event('change', { bubbles: true })); }
  fixture.detectChanges(); equal(count(), '2 exécution(s) · 0 sélectionnée(s) pour comparaison', 'compteur remis à zéro');
  equal(compare.disabled, true, 'comportement du bouton de comparaison conservé');
  for (const [index, id] of ['passed-row', 'unknown-row'].entries()) {
    const row = rows[index], actions = row.querySelector('.row-actions')!;
    equal(row.querySelector('app-status-badge')?.textContent, index === 0 ? 'PASSED' : 'UNKNOWN', 'statut réel conservé');
    const link = actions.querySelector('a.ghost-button') as HTMLAnchorElement;
    const button = actions.querySelector('button.ghost-button') as HTMLButtonElement;
    equal(link.textContent?.trim(), 'Consulter', 'texte lisible conservé'); equal(button.textContent?.trim(), 'Métadonnées', 'texte de l’action');
    assert(link.getAttribute('aria-label')?.includes(id) && button.getAttribute('aria-label')?.includes(id), 'libellés accessibles propres à chaque ligne');
    equal(actions.querySelectorAll('svg[aria-hidden=true]').length, 2, 'icônes décoratives œil et information');
    equal(button.type, 'button', 'aucune soumission de formulaire');
    const url = new URL(link.getAttribute('href')!, dom.window.location.href);
    equal(url.pathname, '/execution-history/'+id, 'destination propre à la ligne'); equal(url.searchParams.get('projectId'), project.id, 'contexte conservé');
    button.click(); fixture.detectChanges();
    equal(metadataReads[index], id, 'lecture des métadonnées de la bonne exécution');
    assert(root.querySelector('article')?.textContent?.includes(id+'.xml'), 'informations techniques affichées');
    fixture.ngZone!.run(() => link.dispatchEvent(new dom.window.MouseEvent('click', { bubbles: true, cancelable: true, button: 0 })));
    await fixture.whenStable();
    equal(TestBed.inject(Router).url, '/execution-history/'+id+'?projectId='+project.id, 'navigation réelle vers le détail');
  }
  fixture.destroy();
});

const multiProjectNotice = 'La consultation globale multi-projets n’est pas disponible avec l’API actuelle. Les résultats sont limités au projet de travail.';

test('notification Historique : annonce info et fermeture manuelle sans bloc permanent', () => {
  const clock = new VirtualTimeScheduler();
  TestBed.configureTestingModule({ providers: [{ provide: UI_TOAST_SCHEDULER, useValue: clock }] });
  const h = historyPage();
  const outlet = TestBed.createComponent(UiToastOutletComponent); outlet.detectChanges();
  document.body.appendChild(outlet.nativeElement);
  const toast = outlet.nativeElement.querySelector('app-ui-toast')!;
  equal(toast.querySelector('[role=status]')?.textContent?.replace('×', '').trim(), multiProjectNotice, 'message exact');
  equal(toast.querySelector('[role=status]')?.getAttribute('aria-live'), 'polite', 'annonce non urgente');
  equal(h.root.querySelector('app-ui-toast'), null, 'rendu seulement dans la sortie globale');
  assert(!h.root.textContent?.includes(multiProjectNotice), 'aucun bloc permanent');
  const close = toast.querySelector('button') as HTMLButtonElement;
  assert(close.getAttribute('aria-label')?.includes('Fermer la notification'), 'nom accessible');
  close.focus(); equal(document.activeElement, close, 'bouton accessible au clavier'); close.click(); outlet.detectChanges();
  equal(toast.querySelector('.toast-shell')?.getAttribute('aria-hidden'), 'true', 'fermeture immédiatement prise en compte');
  clock.maxFrames = 180; clock.flush(); outlet.detectChanges();
  equal(outlet.nativeElement.querySelector('.toast-shell'), null, 'retirée après le fondu');
  h.component.filters.status = 'UNKNOWN'; h.component.applyFilters(); h.component.changeProject(otherProject.id); h.component.resetFilters(); h.fixture.detectChanges(); outlet.detectChanges();
  assert(!outlet.nativeElement.textContent.includes(multiProjectNotice), 'filtres, projet et reset ne réaffichent pas la notification multi-projets');
  h.fixture.destroy(); outlet.destroy(); equal(clock.actions.length, 0, 'timers nettoyés');
});

test('notification Historique : huit secondes puis fondu, nouvelle visite avec nouvelle notification', () => {
  const clock = new VirtualTimeScheduler();
  TestBed.configureTestingModule({ providers: [{ provide: UI_TOAST_SCHEDULER, useValue: clock }] });
  const h = historyPage();
  const outlet = TestBed.createComponent(UiToastOutletComponent); outlet.detectChanges();
  clock.maxFrames = 7999; clock.flush(); outlet.detectChanges();
  assert(outlet.nativeElement.querySelector('.toast-shell:not(.is-closing)'), 'reste visible avant huit secondes');
  clock.maxFrames = 8000; clock.flush(); outlet.detectChanges();
  assert(outlet.nativeElement.querySelector('.is-closing'), 'fermeture déclenchée exactement à huit secondes');
  clock.maxFrames = 8180; clock.flush(); outlet.detectChanges();
  equal(outlet.nativeElement.querySelector('.toast-shell'), null, 'notification retirée');
  h.fixture.destroy();
  const returned = TestBed.createComponent(ExecutionHistoryComponent); returned.detectChanges(); outlet.detectChanges();
  assert(outlet.nativeElement.querySelector('.toast-shell:not(.is-closing)'), 'nouvelle visite réaffiche la notification');
  returned.destroy(); outlet.destroy(); equal(clock.actions.length, 0, 'pas de temporisation après navigation');
});

test('toast partagé : position sous l’en-tête et nettoyage avant expiration', () => {
  const clock = new VirtualTimeScheduler();
  TestBed.configureTestingModule({ providers: [{ provide: UI_TOAST_SCHEDULER, useValue: clock }] });
  const header = document.createElement('header'); header.className = 'topbar'; let bottom = 120;
  header.getBoundingClientRect = () => ({ bottom } as DOMRect); document.body.appendChild(header);
  const fixture = TestBed.createComponent(UiToastComponent); fixture.componentRef.setInput('message', multiProjectNotice); fixture.detectChanges();
  equal(fixture.nativeElement.style.getPropertyValue('--ui-toast-top'), '132px', 'sous l’en-tête');
  bottom = 220; window.dispatchEvent(new dom.window.Event('resize'));
  equal(fixture.nativeElement.style.getPropertyValue('--ui-toast-top'), '232px', 'position recalculée au redimensionnement');
  fixture.destroy(); equal(clock.actions.length, 0, 'minuterie annulée à la destruction');
  bottom = 300; window.dispatchEvent(new dom.window.Event('resize'));
  equal(fixture.nativeElement.style.getPropertyValue('--ui-toast-top'), '232px', 'écouteur de taille retiré'); header.remove();
});


for (const tone of ['success', 'error', 'warning', 'info'] as NotificationTone[]) {
  test('toast '+tone+' : variante, titre, accessibilité et délai par défaut', () => {
    const clock = new VirtualTimeScheduler();
    TestBed.configureTestingModule({ providers: [{ provide: UI_TOAST_SCHEDULER, useValue: clock }] });
    const notifications = TestBed.inject(UiNotificationService);
    const fixture = TestBed.createComponent(UiToastOutletComponent);
    notifications.show(tone, 'Message serveur', { title: 'Résultat' }); fixture.detectChanges();
    const root = fixture.nativeElement as HTMLElement;
    const message = root.querySelector('.ui-message')!;
    equal(message.getAttribute('data-tone'), tone === 'error' ? 'danger' : tone, 'palette commune');
    equal(message.getAttribute('role'), tone === 'error' ? 'alert' : 'status', 'annonce appropriée');
    equal(message.getAttribute('aria-live'), tone === 'error' ? 'assertive' : 'polite', 'priorité ARIA');
    equal(root.querySelector('.toast-title')?.textContent, 'Résultat', 'titre facultatif');
    assert(root.querySelector('svg[aria-hidden=true] path'), 'icône décorative de variante');
    clock.maxFrames = NOTIFICATION_DURATION[tone] - 1; clock.flush(); fixture.detectChanges();
    assert(root.querySelector('.toast-shell:not(.is-closing)'), 'visible avant expiration');
    clock.maxFrames++; clock.flush(); fixture.detectChanges();
    assert(root.querySelector('.is-closing'), 'expiration au délai attendu');
    clock.maxFrames += 180; clock.flush(); fixture.detectChanges();
    equal(notifications.notices().length, 0, 'notification retirée du service');
    equal(root.querySelector('.toast-shell'), null, 'aucun résidu DOM');
    fixture.destroy(); equal(clock.actions.length, 0, 'aucun timer restant');
  });
}

test('notifications : dédoublonnage, remplacement unique, durée configurable et nettoyage', () => {
  const clock = new VirtualTimeScheduler();
  TestBed.configureTestingModule({ providers: [{ provide: UI_TOAST_SCHEDULER, useValue: clock }] });
  const notifications = TestBed.inject(UiNotificationService);
  const fixture = TestBed.createComponent(UiToastOutletComponent);
  notifications.show('info', 'Même information'); fixture.detectChanges();
  const id = notifications.notices()[0].id;
  clock.schedule(() => {}, 2000); clock.maxFrames = 2000; clock.flush();
  notifications.show('info', 'Même information'); fixture.detectChanges();
  equal(notifications.notices()[0].id, id, 'pas de réémission');
  equal(clock.actions.length, 1, 'pas de second timer');
  notifications.show('warning', 'Nouvel avertissement', { durationMs: 1200 }); fixture.detectChanges();
  equal(fixture.nativeElement.querySelectorAll('app-ui-toast').length, 1, 'aucune accumulation');
  equal(clock.actions.length, 1, 'ancien timer détruit');
  notifications.dismiss(id); fixture.detectChanges();
  equal(notifications.notices().length, 1, 'fermeture tardive ne supprime pas le remplaçant');
  clock.maxFrames = 3199; clock.flush(); fixture.detectChanges();
  assert(fixture.nativeElement.querySelector('.toast-shell:not(.is-closing)'), 'durée configurée respectée');
  clock.maxFrames = 3200; clock.flush(); fixture.detectChanges();
  assert(fixture.nativeElement.querySelector('.is-closing'), 'expiration configurable');
  fixture.destroy(); equal(clock.actions.length, 0, 'timer de disparition nettoyé');
});

test('notifications : ne volent pas le focus et nouvelle occurrence possible après fermeture', () => {
  const clock = new VirtualTimeScheduler();
  TestBed.configureTestingModule({ providers: [{ provide: UI_TOAST_SCHEDULER, useValue: clock }] });
  const notifications = TestBed.inject(UiNotificationService);
  const fixture = TestBed.createComponent(UiToastOutletComponent);
  const input = document.createElement('input'); document.body.appendChild(input); input.focus();
  notifications.show('error', 'Échec opération'); fixture.detectChanges();
  equal(document.activeElement, input, 'saisie non interrompue');
  const id = notifications.notices()[0].id;
  fixture.nativeElement.querySelector('button').click();
  clock.maxFrames = 180; clock.flush(); fixture.detectChanges();
  equal(notifications.notices().length, 0, 'fermeture manuelle');
  notifications.show('error', 'Échec opération'); fixture.detectChanges();
  assert(notifications.notices()[0].id !== id, 'nouvel événement après fermeture autorisé');
  notifications.show('info', '   '); fixture.detectChanges();
  equal(notifications.notices()[0].message, 'Échec opération', 'messages vides ignorés');
  fixture.destroy(); input.remove(); equal(clock.actions.length, 0, 'timers annulés');
});

test('Historique : nouveau projet sans exécution, requête bornée et réponse vide sans erreur', () => {
  const h = historyPage();
  const notifications = TestBed.inject(UiNotificationService); notifications.dismiss();
  h.component.changeProject(otherProject.id);
  const read = h.reads[h.reads.length - 1];
  equal(read.projectId, otherProject.id, 'identifiant du projet sélectionné transmis');
  equal(read.filters.scenarioId, undefined, 'pas de scénario précédent');
  equal(read.filters.versionId, undefined, 'pas de version précédente');
  equal(read.filters.environmentId, undefined, 'aucun environnement implicite');
  equal(read.filters.page, 0, 'première page'); equal(read.filters.size, 25, 'taille');
  equal(read.filters.sort, 'queuedAt,desc', 'tri contractuel');
  notifications.dismiss();
  read.response.next({ content: [], page: 0, size: 25, totalElements: 0, sort: 'queuedAt,desc' });
  h.fixture.detectChanges();
  equal(h.component.error, '', 'aucune erreur inventée');
  equal(h.component.loadFailed, false, 'lecture réussie même vide');
  assert(h.root.textContent?.includes('Aucune exécution pour ces filtres'), 'vide explicite');
  equal(notifications.notices().length, 0, 'aucun toast d’erreur pour un vide légitime');
  h.fixture.destroy();
});

for (const [status, code, text] of [
  [400, 'EXECUTION_HISTORY_FILTER_INVALID', 'paramètres de recherche'],
  [401, 'ACTOR_INVALID', 'identité utilisée'],
  [403, 'PROJECT_PERMISSION_DENIED', 'refusé par le serveur'],
  [404, 'NOT_FOUND', 'introuvable'],
  [500, 'INTERNAL_ERROR', 'lecture de l’historique a échoué'],
  [0, '', 'Impossible de joindre le serveur']
] as const) {
  test('Historique : HTTP '+status+' distingué d’un vide, notification et réessai persistant', () => {
    const h = historyPage();
    h.reads[0].response.error({ status, error: { code } }); h.fixture.detectChanges();
    assert(h.component.error.includes(text), 'diagnostic précis');
    if (status) assert(h.component.error.includes('HTTP '+status), 'statut préservé');
    if (code) assert(h.component.error.includes(code), 'code métier préservé');
    equal(TestBed.inject(UiNotificationService).notices()[0]?.tone, 'error', 'toast erreur');
    equal(h.component.items.length, 0, 'aucun ancien résultat');
    assert(!h.root.textContent?.includes('Aucune exécution pour ces filtres'), 'échec pas présenté comme vide');
    TestBed.inject(UiNotificationService).dismiss(); h.fixture.detectChanges();
    assert(h.root.querySelector('[role=alert]'), 'état persistant après disparition toast');
    const retry = Array.from(h.root.querySelectorAll('button')).find(button => button.textContent?.trim() === 'Réessayer la lecture')!;
    retry.click(); h.fixture.detectChanges();
    equal(h.reads.length, 2, 'réessai lecture uniquement');
    equal(h.reads[1].projectId, h.reads[0].projectId, 'périmètre conservé');
    h.reads[1].response.next({ content: [], page: 0, size: 25, totalElements: 0, sort: 'queuedAt,desc' }); h.fixture.detectChanges();
    equal(h.component.error, '', 'rétablissement confirmé');
    h.fixture.destroy();
  });
}

test('Historique : erreur tardive de l’ancien projet ignorée, résultat et notification isolés', () => {
  const h = historyPage();
  h.component.changeProject(otherProject.id); h.result(1, 'courant', 'UNKNOWN');
  const notifications = TestBed.inject(UiNotificationService); notifications.dismiss();
  h.reads[0].response.error({ status: 403, error: { code: 'PROJECT_PERMISSION_DENIED' } }); h.fixture.detectChanges();
  equal(h.component.items[0]?.id, 'courant', 'résultat courant conservé');
  equal(h.component.error, '', 'aucune erreur de l’ancien projet');
  equal(notifications.notices().length, 0, 'aucun toast tardif');
  h.fixture.destroy();
});

test('Historique : limite de comparaison notifiée sans bandeau permanent ni doublon', () => {
  const h = historyPage();
  const notifications = TestBed.inject(UiNotificationService); notifications.dismiss();
  h.component.toggleComparison('a', true); h.component.toggleComparison('b', true);
  h.component.toggleComparison('c', true); h.fixture.detectChanges();
  const id = notifications.notices()[0]?.id;
  equal(notifications.notices()[0]?.tone, 'warning', 'avertissement');
  h.component.toggleComparison('c', true); h.fixture.detectChanges();
  equal(notifications.notices()[0]?.id, id, 'avertissement non dupliqué');
  equal(h.component.selectedIds.size, 2, 'règle de comparaison conservée');
  assert(!h.root.textContent?.includes('Deux exécutions au maximum'), 'plus de bandeau transitoire');
  h.fixture.destroy();
});

test('Historique : erreur de métadonnées distincte de l’historique consultable', () => {
  const h = historyPage();
  const response = new Subject<PersistedExecutionReport[]>();
  TestBed.inject(RobotExecutionHistoryService).reports = () => response;
  h.result(0, 'execution-passee');
  h.component.select(h.component.items[0]);
  response.error({ status: 500 }); h.fixture.detectChanges();
  equal(h.component.error, '', 'pas d’erreur globale de liste');
  equal(h.component.loadFailed, false, 'historique toujours consultable');
  equal(h.component.items.length, 1, 'résultat préservé');
  assert(h.component.reportError.includes('indisponibles'), 'indisponibilité persistante des rapports');
  equal(TestBed.inject(UiNotificationService).notices()[0]?.tone, 'error', 'erreur technique notifiée');
  assert(h.root.textContent?.includes('Réessayer les métadonnées'), 'réessai ciblé disponible');
  h.fixture.destroy();
});

test('Historique : validation des dates attachée aux filtres, indépendante d’une erreur de lecture', () => {
  const h = historyPage();
  h.reads[0].response.error({ status: 403, error: { code: 'PROJECT_PERMISSION_DENIED' } });
  const error = h.component.error;
  const notifications = TestBed.inject(UiNotificationService); notifications.dismiss();
  h.component.filtersOpen = true; h.component.filters.from = '2026-10-31T10:00'; h.component.filters.to = '2026-10-30T10:00';
  h.component.applyFilters(); h.fixture.detectChanges();
  assert(h.root.querySelector('.history-filters [role=alert]')?.textContent?.includes('dates'), 'correction visible dans le formulaire');
  equal(h.component.error, error, 'erreur de lecture non écrasée');
  equal(h.reads.length, 1, 'aucun appel REST invalide');
  equal(notifications.notices().length, 0, 'validation locale sans toast');
  h.fixture.destroy();
});

test('Environnement : URL Runner vide ou blanche bloquée avant REST avec erreur attachée au champ', () => {
  const h = projectsPage(); h.component.editProject(project); h.component.newEnvironment();
  for (const runnerUrl of ['', '   ']) {
    h.component.environmentDraft.runnerBaseUrl = runnerUrl;
    h.component.saveEnvironment(); h.fixture.detectChanges();
    equal(h.writes.length, 0, 'aucun POST/PUT invalide');
    equal(h.component.saving, false, 'pas d’attente serveur');
    equal(h.root.querySelector('#runner-url-error')?.textContent, "L'URL du service d'exécution Robot est obligatoire.", 'message demandé');
    equal(h.root.querySelector('input[name=runnerBaseUrl]')?.getAttribute('aria-invalid'), 'true', 'champ identifié');
    assert(h.root.querySelector('input[name=runnerBaseUrl]')?.getAttribute('aria-describedby')?.includes('runner-url-error'), 'erreur associée');
  }
  h.fixture.destroy();
});

test('Environnement : formulaire et service REST transmettent la cible Runner exacte dans le JSON', async () => {
  let request: { url: string; body: unknown } | undefined;
  const api = new TestProjectService({ post: (url: string, body: unknown) => {
    request = { url, body: JSON.parse(JSON.stringify(body)) }; return of({});
  } } as never);
  api.getAdminToken = () => '';
  const h = projectsPage([project], { createEnvironment: api.createEnvironment.bind(api) });
  h.component.editProject(project); h.component.newEnvironment();
  h.component.environmentDraft.browserBaseUrl = 'https://browser.example.test';
  h.fixture.detectChanges(); await h.fixture.whenStable(); h.fixture.detectChanges();
  const runner = h.root.querySelector<HTMLInputElement>('input[name=runnerBaseUrl]')!;
  assert(runner.parentElement?.textContent?.includes("URL du service d'exécution Robot"), 'libellé explicite');
  assert(h.root.querySelector('#runner-url-help')?.textContent?.includes('cible testée'), 'sémantique de la cible expliquée');
  runner.value = 'https://target.example.test'; runner.dispatchEvent(new dom.window.Event('input', { bubbles: true }));
  await h.fixture.whenStable(); h.fixture.detectChanges();
  h.root.querySelector('.environment-form')!.dispatchEvent(new dom.window.Event('submit', { bubbles: true })); h.fixture.detectChanges();
  equal(request?.url, '/api/test-projects/p/environments', 'route réelle du service');
  const body = request?.body as Record<string, unknown>;
  equal(body.runnerBaseUrl, 'https://target.example.test', 'champ cible transmis sans substitution');
  equal(body.browserBaseUrl, 'https://browser.example.test', 'URL navigateur distincte');
  equal(body.code, 'LOCAL', 'code transmis'); equal(body.name, 'Local', 'nom transmis');
  equal(body.active, true, 'état transmis');
  equal(h.component.environmentErrors.runnerBaseUrl, undefined, 'aucune erreur inventée');
  h.fixture.destroy();
});

test('Environnement : erreur REST 400 runnerBaseUrl utilise code, field et message', () => {
  const response = new Subject<unknown>();
  const h = projectsPage([project], { createEnvironment: () => response });
  h.component.editProject(project); h.component.newEnvironment();
  h.component.environmentDraft.runnerBaseUrl = 'https://target.example.test'; h.component.saveEnvironment();
  response.error({ status: 400, error: { code: 'PROJECT_DATA_INVALID', field: 'runnerBaseUrl', message: 'ne doit pas être vide' } }); h.fixture.detectChanges();
  equal(h.root.querySelector('#runner-url-error')?.textContent, "L'URL du service d'exécution Robot est obligatoire.", 'message exact sans générique');
  equal(h.component.message, '', 'pas de faux refus de jeton');
  h.component.clearEnvironmentError('runnerBaseUrl'); h.fixture.detectChanges();
  equal(h.root.querySelector('#runner-url-error'), null, 'correction du champ efface son erreur');
  h.fixture.destroy();
});

for (const [status, code, text] of [
  [401, 'ADMIN_TOKEN_INVALID', 'Accès refusé par le serveur'],
  [403, 'PROJECT_PERMISSION_DENIED', 'permission insuffisante'],
  [404, 'PROJECT_CONTEXT_NOT_FOUND', 'introuvable'],
  [409, 'PROJECT_CONFIGURATION_INVALID', 'Hôte cible refusé']
] as const) {
  test('Environnement : HTTP '+status+' reste distinct d’une URL obligatoire', () => {
    const response = new Subject<unknown>();
    const h = projectsPage([project], { updateEnvironment: () => response });
    h.component.editProject(project);
    h.component.editEnvironment({ id: 'env', projectId: project.id, code: 'LOCAL', name: 'Local',
      browserBaseUrl: 'https://browser.example.test', runnerBaseUrl: 'https://target.example.test', active: true });
    h.component.saveEnvironment();
    response.error({ status, error: { code, message: status === 409 ? 'Hôte cible refusé' : code } }); h.fixture.detectChanges();
    assert(h.root.querySelector('[role=alert]')?.textContent?.includes(text), 'erreur exacte');
    equal(h.component.environmentErrors.runnerBaseUrl, undefined, 'pas d’erreur de champ inventée');
    equal(h.component.showEnvironmentForm, true, 'brouillon conservé');
    h.fixture.destroy();
  });
}

test('Environnement : erreur serveur tardive ne contamine pas un autre projet', () => {
  const response = new Subject<unknown>();
  const h = projectsPage([project, otherProject], { createEnvironment: () => response });
  h.component.editProject(project); h.component.newEnvironment();
  h.component.environmentDraft.runnerBaseUrl = 'https://target.example.test'; h.component.saveEnvironment();
  h.component.editProject(otherProject);
  response.error({ status: 400, error: { code: 'PROJECT_DATA_INVALID', field: 'runnerBaseUrl', message: 'ne doit pas être vide' } });
  equal(h.component.message, '', 'pas d’erreur de l’ancien projet');
  equal(h.component.environmentErrors.runnerBaseUrl, undefined, 'pas d’erreur de champ tardive');
  h.fixture.destroy();
});


function deletionDialog(allowed = true) {
  const proof = { name: 'Mon projet', token: 'server-stamp', allowed, blockers: allowed ? [] : ['Version publiée'] };
  const deleted = new Subject<void>(); const requested = new Subject<typeof proof>();
  let optionLoads = 0, deleteCalls = 0, emitted = 0;
  TestBed.configureTestingModule({ imports: [DeleteActionComponent], providers: [{ provide: DeletionService,
    useValue: { options: () => { optionLoads++; return requested; }, delete: () => { deleteCalls++; return deleted; } } }] });
  const fixture = TestBed.createComponent(DeleteActionComponent);
  fixture.componentRef.setInput('target', { projectId: 'p1', type: 'PROJECT' }); fixture.detectChanges();
  fixture.componentInstance.deleted.subscribe(() => emitted++);
  const root = fixture.nativeElement as HTMLElement, component = fixture.componentInstance;
  const open = () => { component.openDialog(); requested.next(proof); requested.complete(); fixture.detectChanges(); };
  return {fixture, root, component, proof, deleted, requested, open,
    loads: () => optionLoads, calls: () => deleteCalls, emits: () => emitted};
}

test('Suppression : aucune lecture ni mutation avant ouverture explicite', () => {
  const h=deletionDialog(); equal(h.loads(),0,'lecture différée'); equal(h.calls(),0,'aucune écriture');
  h.open(); equal(h.loads(),1,'lecture serveur'); assert(h.root.querySelector('dialog[open]'),'dialogue ouvert');
  equal(h.root.querySelector('dialog')?.getAttribute('aria-label'),'Confirmation de suppression définitive','dialogue nommé');
  h.fixture.destroy();
});
test('Suppression : dépendances serveur bloquantes empêchent la confirmation', () => {
  const h=deletionDialog(false); h.open();
  assert(h.root.textContent?.includes('Version publiée'),'motif visible');
  assert(!h.root.querySelector('input'),'pas de confirmation possible');
  h.component.confirmation=h.proof.name; h.component.submit(); equal(h.calls(),0,'refus non contourné');h.fixture.destroy();
});
test('Suppression : nom exact obligatoire et annulation sans mutation', () => {
  const h=deletionDialog();h.open();h.component.confirmation='mon projet';h.component.submit();equal(h.calls(),0,'casse exacte');
  h.component.close();equal(h.calls(),0,'annulation');assert(!h.root.querySelector('dialog[open]'),'dialogue fermé');h.fixture.destroy();
});
test('Suppression : une seule requête et succès seulement après confirmation backend', () => {
  const h=deletionDialog();h.open();h.component.confirmation=h.proof.name;h.component.submit();h.component.submit();
  equal(h.calls(),1,'double soumission interdite');equal(h.emits(),0,'pas de succès anticipé');equal(TestBed.inject(UiNotificationService).notices().length,0,'pas de toast anticipé');
  const cancel=new Event('cancel',{cancelable:true});h.component.cancel(cancel);assert(cancel.defaultPrevented,'Escape bloqué pendant transaction');
  h.deleted.next();equal(h.emits(),1,'succès confirmé');equal(TestBed.inject(UiNotificationService).notices()[0].tone,'success','toast commun');h.fixture.destroy();
});
test('Suppression : conflit persistant, notification erreur et nouvelle inspection obligatoire', () => {
  const h=deletionDialog();h.open();h.component.confirmation=h.proof.name;h.component.submit();h.deleted.error({status:409,error:{message:'Données modifiées'}});h.fixture.detectChanges();
  assert(h.root.querySelector('[role=alert]')?.textContent?.includes('Données modifiées'),'erreur lisible');
  equal(h.emits(),0,'pas de succès');h.component.submit();equal(h.calls(),1,'pas de répétition obsolète');
  h.component.refresh();equal(h.loads(),2,'nouvelle inspection explicite');h.fixture.destroy();
});
test('Suppression : changement de cible ignore les réponses tardives', () => {
  const h=deletionDialog();h.component.openDialog();h.fixture.componentRef.setInput('target',{projectId:'p2',type:'PROJECT'});h.fixture.detectChanges();
  h.requested.next(h.proof);equal(h.component.options,undefined,'ancienne réponse ignorée');h.fixture.destroy();
});
test('Suppression : destruction annule une réponse de mutation tardive', () => {
  const h=deletionDialog();h.open();h.component.confirmation=h.proof.name;h.component.submit();h.fixture.destroy();h.deleted.next();equal(h.emits(),0,'pas de succès sur composant détruit');
});
test('Projets : suppression confirmée efface seulement le contexte supprimé et conserve les filtres', () => {
  const h=projectsPage();h.context.selectProject(project);h.component.search='Edu';h.component.statusFilter='active';
  h.component.projectDeleted(project.id);equal(h.context.project$.value,undefined,'contexte supprimé nettoyé');
  equal(h.component.search,'Edu','recherche conservée');equal(h.component.statusFilter,'active','statut conservé');equal(h.refreshes(),1,'contexte rechargé');h.fixture.destroy();
});
test('Projets : suppression d’un autre projet préserve le projet de travail', () => {
  const h=projectsPage();h.context.selectProject(project);h.component.projectDeleted(otherProject.id);
  equal(h.context.project$.value?.id,project.id,'autre projet préservé');h.fixture.destroy();
});
for (const [type,suffix] of [
  ['PROJECT',''],['SCENARIO','/scenarios/i'],['VERSION','/scenarios/s/versions/i'],
  ['KEYWORD','/robot-catalog/keywords/i/permanent'],['ARGUMENT','/robot-catalog/keywords/s/arguments/i'],['CATALOG','/robot-catalog/configuration']
] as const) test(`Suppression REST ${type} : route, confirmation sans jeton administratif`, () => {
  let url='', args: any;
  TestBed.configureTestingModule({providers:[{provide:HttpClient,useValue:{delete:(path:string,options:any)=>{url=path;args=options;return of(undefined);}}},
    {provide:TestProjectService,useValue:{getAdminToken:()=> 'isolated-admin'}}]});
  const key: DeletionKey={projectId:'p',type,parentId:'s',itemId:'i'};
  TestBed.inject(DeletionService).delete(key,{name:'Name',token:'proof',allowed:true,blockers:[]},'Name').subscribe();
  equal(url,'/api/test-projects/p'+suffix,'route dédiée');equal(args.body.expectedToken,'proof','précondition');equal(args.body.confirmationName,'Name','nom exact');
  equal(args.headers?.get('X-EduPilot-Admin-Token') ?? null,null,'aucun secret navigateur');
});


test('Scénarios : corbeilles de scénario et de versions vérifiées par le serveur, y compris les DRAFT protégés', () => {
  TestBed.configureTestingModule({ imports:[ScenarioWorkflowCardComponent],providers:[
    {provide:ScenarioWorkflowCenterService,useValue:{currentVersion:()=>undefined,latestExecution:()=>undefined}},
    {provide:DeletionService,useValue:{eligibility:(key:DeletionKey)=>of({name:'Scénario',token:'stamp',allowed:false,blockers:[key.itemId==='v1'?'Une version publiée doit être conservée.':'Ce scénario possède une validation métier historique.']})}}]});
  const fixture=TestBed.createComponent(ScenarioWorkflowCardComponent);
  fixture.componentRef.setInput('item',{scenario:{id:'s',projectId:'p',businessName:'Scénario',status:'ACTIVE'},executions:[],versions:[
    {id:'v1',versionNumber:1,publicationStatus:'PUBLISHED'}, {id:'v2',versionNumber:2,publicationStatus:'DRAFT'}]});
  fixture.componentRef.setInput('expanded',true);fixture.detectChanges();
  equal(fixture.nativeElement.querySelector('[data-version-id=v1] .trash-action').getAttribute('aria-disabled'),'true','publication protégée');
  equal(fixture.nativeElement.querySelector('[data-version-id=v2] .trash-action').getAttribute('aria-disabled'),'true','DRAFT protégé par le serveur');
  equal(fixture.nativeElement.querySelectorAll('app-delete-icon').length,3,'scénario et deux versions');
  assert(!fixture.nativeElement.querySelector('button app-delete-icon'),'aucun bouton imbriqué');
  fixture.destroy();
});
for (const mode of ['draft','published','denied','archived','inactive'] as const) test(`Scénarios Finaliser : ${mode}`,()=>{
  TestBed.configureTestingModule({imports:[ScenarioWorkflowCardComponent],providers:[
    {provide:ScenarioWorkflowCenterService,useValue:{currentVersion:()=>undefined}},
    {provide:SecurityContextService,useValue:{...securityContextFixtureProvider().useValue,can:()=>mode!=='denied'}},
    {provide:DeletionService,useValue:{eligibility:()=>of({name:'Scénario',allowed:false,blockers:[]})}}]});
  const fixture=TestBed.createComponent(ScenarioWorkflowCardComponent);
  fixture.componentRef.setInput('item',{scenario:{id:'s',projectId:'p',businessName:'Élèves',status:mode==='archived'?'ARCHIVED':'ACTIVE'},executions:[],versions:
    mode==='published'?[{id:'v1',versionNumber:1,publicationStatus:'PUBLISHED'}]:[{id:'v1',versionNumber:1,publicationStatus:'PUBLISHED'},{id:'v2',versionNumber:2,publicationStatus:'DRAFT'},{id:'v3',versionNumber:3,publicationStatus:'DRAFT'}]});
  fixture.componentRef.setInput('editableProject',mode!=='inactive');fixture.detectChanges();
  const buttons=fixture.nativeElement.querySelectorAll('.finalize-button');equal(buttons.length,mode==='draft'?1:0,'une seule action selon statut et droits');
  if(mode==='draft') {
    let selected='';fixture.componentInstance.finalize.subscribe(v=>selected=v);buttons[0].click();
    equal(selected,'v3','dernière version DRAFT ciblée');assert(buttons[0].getAttribute('aria-label').includes('Élèves'),'nom accessible');
    assert(!buttons[0].closest('.card-heading'),'aucun bouton imbriqué');
  }
  fixture.destroy();
});

test('Scénarios : actualisation après suppression conserve les filtres et les autres sélections', () => {
  // Exercise the callback without initializing page data loaders or business actions.
  const page=Object.create(ScenarioWorkflowCenterComponent.prototype) as ScenarioWorkflowCenterComponent;
  page.selectedFilter='DRAFT'; page.expandedId='deleted'; page.selectedVersionByScenario={deleted:'v2',kept:'v1'};
  page.onDeleted('deleted');equal(page.expandedId,undefined,'panneau concerné fermé');
  equal(page.selectedVersionByScenario.deleted,undefined,'sélection supprimée');equal(page.selectedVersionByScenario.kept,'v1','autre version conservée');
  equal(page.selectedFilter,'DRAFT','filtre conservé');
});


const projectDeletionAllowed: DeletionOptions = { name: project.name, token: 'server-token', allowed: true, blockers: [] };
const projectDeletionBlocked: DeletionOptions = { ...projectDeletionAllowed, allowed: false, blockers: ['3 scénarios associés.', '5 exécutions à conserver.'] };
function projectTrash(h: ReturnType<typeof projectsPage>) {
  return h.fixture.debugElement.query(By.directive(ProjectDeleteActionComponent)).componentInstance as ProjectDeleteActionComponent;
}
test('Projets corbeille : à droite du badge, rouge si autorisée, sans gros bouton dans les détails', () => {
  const h=projectsPage([project],{}, {projectOptions:()=>of(projectDeletionAllowed)});
  const badge=h.root.querySelector('.project-status-actions app-status-badge')!;
  equal(badge.nextElementSibling?.tagName.toLowerCase(),'app-project-delete-action','juste après le badge');
  const button=h.root.querySelector('.trash-action')!;
  assert(button.classList.contains('is-allowed'),'rouge uniquement si serveur autorise');equal(button.textContent?.trim(),'','icône seule');
  assert(button.querySelector('svg.trash-2'),'tracé trash-2');equal(button.getAttribute('aria-disabled'),'false','action disponible');
  h.component.editProject(project);h.fixture.detectChanges();equal(h.root.querySelector('#project-details app-delete-action'),null,'ancien bouton retiré');h.fixture.destroy();
});
test('Projets corbeille : dépendances précises, grisée, focusable et aucun DELETE', () => {
  let reads=0;const api={projectOptions:()=>{reads++;return of(projectDeletionBlocked);},delete:()=>{throw new Error('DELETE interdit');}};
  const h=projectsPage([project],{},api),button=h.root.querySelector('.trash-action') as HTMLButtonElement;
  equal(button.disabled,false,'tooltip accessible sans disabled natif');equal(button.getAttribute('aria-disabled'),'true','désactivation sémantique');
  assert(!button.classList.contains('is-allowed'),'grise');button.click();h.fixture.detectChanges();
  equal(reads,1,'aucun dialogue ni requête supplémentaire');assert(!h.root.querySelector('dialog[open]'),'aucune confirmation');
  const tip=h.root.querySelector('[role=tooltip]')!;assert(tip.classList.contains('is-visible'),'toucher affiche le motif');
  assert(tip.textContent?.includes('3 scénarios associés') && tip.textContent.includes('5 exécutions'),'motifs serveur');
  equal(button.getAttribute('aria-describedby'),tip.id,'description accessible');h.fixture.destroy();
});
test('Projets corbeille : chargement neutre et indisponible', () => {
  const pending=new Subject<DeletionOptions>();const h=projectsPage([project],{}, {projectOptions:()=>pending});
  const button=h.root.querySelector('.trash-action') as HTMLButtonElement;
  equal(button.getAttribute('aria-busy'),'true','vérification en cours');button.click();h.fixture.detectChanges();
  assert(h.root.querySelector('[role=tooltip]')?.textContent?.includes('Vérification des conditions'),'texte de chargement');
  assert(!h.root.querySelector('dialog[open]'),'pas de dialogue anticipé');h.fixture.destroy();
});
for (const [status,code,phrase] of [[403,'PROJECT_PERMISSION_DENIED','droits nécessaires'],[401,'ADMIN_TOKEN_INVALID','identité'],[0,'','Impossible de vérifier'],[503,'DRAFT_SECURITY_UNAVAILABLE','Impossible de vérifier']] as const)
  test(`Projets corbeille : HTTP ${status} / ${code} ne donne jamais une autorisation`, () => {
    const h=projectsPage([project],{}, {projectOptions:()=>throwError(()=>({status,error:{code,message:'Accès ou opération refusée par le serveur.'}}))});
    assert(h.root.querySelector('[role=tooltip]')?.textContent?.includes(phrase),'diagnostic adapté');
    equal(h.root.querySelector('.trash-action')?.getAttribute('aria-disabled'),'true','suppression interdite');
    projectTrash(h).activate();assert(!h.root.querySelector('dialog[open]'),'aucune action destructive');h.fixture.destroy();
  });
test('Projets corbeille : tooltip clavier, souris et Escape', () => {
  const h=projectsPage([project],{}, {projectOptions:()=>of(projectDeletionBlocked)});
  const button=h.root.querySelector('.trash-action') as HTMLButtonElement, tip=h.root.querySelector('[role=tooltip]')!;
  button.dispatchEvent(new dom.window.Event('focus'));h.fixture.detectChanges();assert(tip.classList.contains('is-visible'),'focus ouvre');
  button.dispatchEvent(new dom.window.KeyboardEvent('keydown',{key:'Escape',bubbles:true}));h.fixture.detectChanges();assert(!tip.classList.contains('is-visible'),'Escape ferme');
  button.parentElement!.dispatchEvent(new dom.window.MouseEvent('mouseenter'));h.fixture.detectChanges();assert(tip.classList.contains('is-visible'),'survol ouvre');
  button.parentElement!.dispatchEvent(new dom.window.MouseEvent('mouseleave'));h.fixture.detectChanges();assert(!tip.classList.contains('is-visible'),'sortie ferme');h.fixture.destroy();
});
test('Projets corbeille : rendus Angular, filtres et détails ne relancent pas les contrôles', () => {
  let reads=0;const h=projectsPage([project],{}, {projectOptions:()=>{reads++;return of(projectDeletionAllowed);}});
  h.fixture.detectChanges();h.fixture.detectChanges();h.component.search='Projet';h.component.statusFilter='active';h.fixture.detectChanges();
  h.component.editProject(project);h.fixture.detectChanges();equal(reads,1,'une vérification par chargement de liste');h.fixture.destroy();
});
test('Projets corbeille : au plus quatre vérifications simultanées et réponses obsolètes ignorées', () => {
  const rows=Array.from({length:6},(_,i)=>({...project,id:'p'+i}));const pending:Subject<DeletionOptions>[]=[];
  const h=projectsPage(rows,{}, {projectOptions:()=>{const reply=new Subject<DeletionOptions>();pending.push(reply);return reply;}});
  equal(pending.length,4,'concurrence bornée');pending[0].next(projectDeletionAllowed);pending[0].complete();equal(pending.length,5,'place libérée');
  const old=pending[1];h.component.refreshDeletionStates();equal(pending.length,9,'ancienne file annulée');old.next(projectDeletionAllowed);
  equal(h.component.deletionStates['p1'].status,'checking','ancienne réponse ignorée');h.fixture.destroy();
});
test('Projets corbeille : réévaluation serveur à l’ouverture de la confirmation', () => {
  let reads=0;const api={projectOptions:()=>of(++reads===1?projectDeletionAllowed:projectDeletionBlocked),delete:()=>{throw new Error('DELETE interdit');}};
  const h=projectsPage([project],{},api);projectTrash(h).activate();h.fixture.detectChanges();
  equal(reads,2,'nouveau contrôle sans utiliser le jeton de la carte');assert(h.root.querySelector('dialog[open]'),'dialogue ouvert');
  assert(h.root.querySelector('dialog')?.textContent?.includes('3 scénarios associés'),'nouvelles dépendances affichées');
  equal(h.root.querySelector('dialog input'),null,'confirmation interdite');h.fixture.destroy();
});
test('Projets corbeille : conflit 409 relit les dépendances et ne soumet pas à nouveau', () => {
  let reads=0,writes=0;const mutation=new Subject<void>();
  const api={projectOptions:()=>of(++reads<3?projectDeletionAllowed:projectDeletionBlocked),delete:()=>{writes++;return mutation;}};
  const h=projectsPage([project],{},api);const trash=projectTrash(h);trash.activate();h.fixture.detectChanges();
  const confirmation=trash.confirmation!;confirmation.confirmation=project.name;confirmation.submit();
  mutation.error({status:409,error:{code:'DELETION_BLOCKED',message:'Des dépendances ont changé.',dependencies:['Nouvelle exécution.']}});h.fixture.detectChanges();
  equal(reads,3,'actualisation après conflit');equal(writes,1,'aucun retry DELETE');confirmation.submit();equal(writes,1,'refus maintenu');
  assert(h.root.querySelector('dialog [role=alert]')?.textContent?.includes('dépendances ont changé'),'motif réel conservé');
  assert(h.root.querySelector('dialog')?.textContent?.includes('5 exécutions'),'dépendances actualisées');
  equal(h.component.projects.length,1,'données conservées');equal(h.root.querySelector('.trash-action')?.getAttribute('aria-disabled'),'true','carte actualisée');h.fixture.destroy();
});
test('Projets corbeille : nouvelle liste et relecture des droits invalident les états mémorisés', () => {
  let reads=0;const h=projectsPage([project],{setAdminToken:()=>{}}, {projectOptions:()=>{reads++;return of(projectDeletionAllowed);}});
  h.component.projectDeleted('other');equal(reads,2,'suppression suivie d’une relecture');
  h.component.refreshAuthorization();equal(h.component.deletionStates[project.id].status,'checking','ancienne autorisation invalidée immédiatement');
  h.fixture.destroy(); // debounce and pending requests are cancelled
});
test('Projets REST : admissibilité vérifiée sans jeton navigateur', () => {
  let url='',headers:any;
  TestBed.configureTestingModule({providers:[{provide:HttpClient,useValue:{get:(path:string,options:any)=>{url=path;headers=options.headers;return of(projectDeletionAllowed);}}},
    {provide:TestProjectService,useValue:{getAdminToken:()=> 'isolated-admin'}}]});
  TestBed.inject(DeletionService).projectOptions('project id').subscribe();
  equal(url,'/api/test-projects/project%20id/project-deletion-options','route additive et encodage');equal(headers?.get('X-EduPilot-Admin-Token') ?? null,null,'aucun secret navigateur');
});


test('Projets corbeille : permission retirée entre carte et dialogue, nom et diagnostic conservés', () => {
  let reads=0;const h=projectsPage([project],{}, {projectOptions:()=>++reads===1?of(projectDeletionAllowed):throwError(()=>({status:403,error:{code:'PROJECT_PERMISSION_DENIED',message:'Accès ou opération refusée par le serveur.'}}))});
  projectTrash(h).activate();h.fixture.detectChanges();
  const dialog=h.root.querySelector('dialog')!;
  assert(dialog.textContent?.includes(project.name),'nom du projet visible même en cas de refus');
  assert(dialog.querySelector('[role=alert]')?.textContent?.includes('droits nécessaires'),'refus explicite');
  equal(dialog.querySelector('input'),null,'aucune confirmation');equal(h.component.deletionStates[project.id].status,'forbidden','carte actualisée');h.fixture.destroy();
});
test('Projets corbeille : destruction ignore une réponse tardive de vérification', () => {
  const pending=new Subject<DeletionOptions>();const h=projectsPage([project],{}, {projectOptions:()=>pending});
  h.fixture.destroy();pending.next(projectDeletionAllowed);equal(h.component.deletionStates[project.id].status,'checking','pas d’état post-destruction');
});

function iconPage(type: DeletionKey['type'], api: object) {
  TestBed.configureTestingModule({imports:[DeleteIconComponent],providers:[{provide:DeletionService,useValue:api}]});
  const fixture=TestBed.createComponent(DeleteIconComponent);
  fixture.componentRef.setInput('target',{projectId:'p',type,parentId:'parent',itemId:'item'});
  fixture.componentRef.setInput('projectName','Élément');fixture.componentRef.setInput('actionLabel','Supprimer cet élément');fixture.detectChanges();
  return {fixture,component:fixture.componentInstance,root:fixture.nativeElement as HTMLElement};
}
const allowedElement: DeletionOptions={name:'Élément',token:'fresh-stamp',allowed:true,blockers:[]};
for(const type of ['SCENARIO','VERSION','KEYWORD','ARGUMENT','CATALOG'] as const) {
  test(`Corbeille ${type} : rouge autorisée et nouvelle vérification avant confirmation`,()=>{
    let reads=0,writes=0;const h=iconPage(type,{eligibility:()=>{reads++;return of(allowedElement);},delete:()=>{writes++;return of(undefined);}});
    assert(h.root.querySelector('.trash-action.is-allowed'),'rouge');equal(reads,1,'lecture initiale');
    h.fixture.detectChanges();h.fixture.detectChanges();equal(reads,1,'aucun appel au rendu');
    h.component.activate();h.fixture.detectChanges();equal(reads,2,'revérification');assert(h.root.querySelector('dialog[open]'),'confirmation');
    h.component.confirmation!.confirmation=allowedElement.name;h.component.confirmation!.submit();equal(writes,1,'une suppression');
    equal(TestBed.inject(UiNotificationService).notices()[0].tone,'success','succès confirmé');h.fixture.destroy();
  });
  test(`Corbeille ${type} : grisée et motif backend précis, sans confirmation ni DELETE`,()=>{
    let writes=0;const h=iconPage(type,{eligibility:()=>of({...allowedElement,allowed:false,blockers:['Validation métier immuable.','Rapports à conserver.']}),delete:()=>{writes++;return of(undefined);}});
    const button=h.root.querySelector('.trash-action') as HTMLButtonElement;equal(button.getAttribute('aria-disabled'),'true','désactivation accessible');assert(!button.disabled,'focus possible');
    button.dispatchEvent(new Event('focus'));h.fixture.detectChanges();assert(h.root.querySelector('[role=tooltip]')?.textContent?.includes('Rapports à conserver.'),'motif exact');
    button.click();h.fixture.detectChanges();assert(!h.root.querySelector('dialog[open]'),'pas de dialogue');equal(writes,0,'pas de DELETE');h.fixture.destroy();
  });
}
for(const [status,fragment] of [[403,'autorisations nécessaires'],[404,'introuvable'],[409,'Données modifiées'],[0,'Impossible de vérifier'],[503,'Impossible de vérifier']] as const)
  test(`Corbeilles : HTTP ${status} reste indisponible et explicite`,()=>{
    const h=iconPage('SCENARIO',{eligibility:()=>throwError(()=>({status,error:{message:'Données modifiées'}}))});
    equal(h.component.allowed,false,'aucune autorisation');assert(h.component.tooltip.includes(status===404?'Données modifiées':fragment),'diagnostic');h.component.activate();h.fixture.detectChanges();assert(!h.root.querySelector('dialog[open]'),'pas de confirmation');h.fixture.destroy();
  });
test('Corbeilles : refus découvert avant confirmation ne montre jamais le dialogue',()=>{
  let reads=0;const h=iconPage('VERSION',{eligibility:()=>of(++reads===1?allowedElement:{...allowedElement,allowed:false,blockers:['Une version publiée doit être conservée.']})});
  h.component.activate();h.fixture.detectChanges();assert(!h.root.querySelector('dialog[open]'),'refus avant dialogue');assert(h.component.tooltip.includes('publiée'),'raison actualisée');h.fixture.destroy();
});
test('Corbeilles : conflit concurrent 409 recharge sans nouvelle suppression automatique',()=>{
  let reads=0,writes=0;const h=iconPage('KEYWORD',{eligibility:()=>of(++reads<3?allowedElement:{...allowedElement,allowed:false,blockers:['Attestation V4 à conserver.']}),delete:()=>{writes++;return throwError(()=>({status:409,error:{code:'DELETION_BLOCKED',dependencies:['Attestation V4 à conserver.']}}));}});
  h.component.activate();h.fixture.detectChanges();h.component.confirmation!.confirmation=allowedElement.name;h.component.confirmation!.submit();h.fixture.detectChanges();
  equal(reads,3,'conditions relues');equal(writes,1,'aucun nouvel essai');equal(h.component.allowed,false,'grisée');assert(h.component.tooltip.includes('Attestation V4'),'raison serveur');h.component.confirmation!.submit();equal(writes,1,'aucun DELETE bloqué');h.fixture.destroy();
});
test('Corbeilles : maximum quatre vérifications partagées, annulation et réponses tardives',()=>{
  const pending:Subject<DeletionOptions>[]=[];TestBed.configureTestingModule({providers:[{provide:DeletionService,useValue:{eligibility:()=>{const reply=new Subject<DeletionOptions>();pending.push(reply);return reply;}}}]});
  const fixtures=Array.from({length:6},(_,i)=>{const f=TestBed.createComponent(DeleteIconComponent);f.componentRef.setInput('projectName','Item');f.componentRef.setInput('target',{projectId:'p',type:'KEYWORD',itemId:'i'+i});f.detectChanges();return f;});
  equal(pending.length,4,'concurrence bornée');equal(fixtures[0].componentInstance.allowed,false,'chargement neutre');
  pending[0].next(allowedElement);pending[0].complete();equal(pending.length,5,'place libérée');
  fixtures[1].destroy();equal(pending.length,6,'annulation libère une place');pending[1].next(allowedElement);equal(fixtures[1].componentInstance.allowed,false,'réponse tardive ignorée');
  fixtures.filter((_,i)=>i!==1).forEach(f=>f.destroy());
});
test('Corbeilles : cible stable ne relance pas les contrôles et changement de projet ignore une ancienne réponse',()=>{
  const pending:Subject<DeletionOptions>[]=[];const h=iconPage('SCENARIO',{eligibility:()=>{const reply=new Subject<DeletionOptions>();pending.push(reply);return reply;}});
  h.fixture.componentRef.setInput('target',{projectId:'p',type:'SCENARIO',parentId:'parent',itemId:'item'});h.fixture.detectChanges();equal(pending.length,1,'clé identique');
  h.fixture.componentRef.setInput('target',{projectId:'other',type:'SCENARIO',itemId:'item'});h.fixture.detectChanges();equal(pending.length,2,'nouveau projet');pending[0].next(allowedElement);equal(h.component.allowed,false,'isolation');
  pending[1].next(allowedElement);pending[1].complete();equal(h.component.allowed,true,'nouvelle réponse');h.fixture.destroy();
});
test('Corbeilles REST : admissibilité authentifiée, projet et parents transmis',()=>{
  let url='',args:any;TestBed.configureTestingModule({providers:[{provide:HttpClient,useValue:{get:(path:string,options:any)=>{url=path;args=options;return of(allowedElement);}}},{provide:TestProjectService,useValue:{getAdminToken:()=> 'test-admin'}}]});
  TestBed.inject(DeletionService).eligibility({projectId:'project id',type:'ARGUMENT',parentId:'keyword',itemId:'argument'}).subscribe();
  equal(url,'/api/test-projects/project%20id/deletion-eligibility','route');equal(args.params.get('parentId'),'keyword','parent');equal(args.params.get('type'),'ARGUMENT','type');equal(args.headers?.get('X-EduPilot-Admin-Token') ?? null,null,'aucun secret navigateur');
});



for(const protectedScenario of [false,true]) test(`Scénarios : ${protectedScenario?'archivage proposé sur protection serveur':'brouillon rouge sans archivage'}`,()=>{
  TestBed.configureTestingModule({imports:[ScenarioWorkflowCardComponent],providers:[
    {provide:ScenarioWorkflowCenterService,useValue:{currentVersion:()=>undefined,latestExecution:()=>undefined}},
    {provide:DeletionService,useValue:{eligibility:()=>of({...allowedElement,allowed:!protectedScenario,archivable:protectedScenario,blockers:protectedScenario?['Validation historique']:[]})}}]});
  const fixture=TestBed.createComponent(ScenarioWorkflowCardComponent);
  fixture.componentRef.setInput('item',{scenario:{id:'s',projectId:'p',businessName:'Scénario',status:'ACTIVE'},versions:[],executions:[]});
  fixture.detectChanges();fixture.detectChanges();
  equal(!!fixture.nativeElement.querySelector('app-scenario-archive-action'),protectedScenario,'action distincte selon serveur');
  equal(fixture.nativeElement.querySelector('.trash-action').classList.contains('is-allowed'),!protectedScenario,'couleur');
  if(!protectedScenario) assert(fixture.nativeElement.textContent.includes('Supprimer définitivement ce brouillon'),'tooltip métier');
});

function archivePage(api: object) {
  TestBed.configureTestingModule({imports:[ScenarioArchiveActionComponent],providers:[{provide:DeletionService,useValue:api}]});
  const fixture=TestBed.createComponent(ScenarioArchiveActionComponent);
  fixture.componentRef.setInput('target',{projectId:'p',type:'SCENARIO',itemId:'s'});
  fixture.componentRef.setInput('name','Scénario protégé');fixture.detectChanges();
  const dialog=fixture.nativeElement.querySelector('dialog');
  dialog.showModal=()=>dialog.setAttribute('open','');dialog.close=()=>dialog.removeAttribute('open');
  return {fixture,component:fixture.componentInstance,dialog};
}
test('Archivage : vérification avant confirmation, annulation sans écriture, succès après reçu',()=>{
  let writes=0;const result=new Subject<void>();
  const h=archivePage({eligibility:()=>of({...allowedElement,allowed:false,archivable:true}),archive:()=>{writes++;return result;}});
  h.component.open();equal(h.dialog.hasAttribute('open'),true,'confirmation ouverte');
  h.component.close();equal(writes,0,'annulation sans POST');
  h.component.open();let archived=0;h.component.archived.subscribe(()=>archived++);
  h.component.confirm();h.component.confirm();equal(writes,1,'double soumission bloquée');equal(archived,0,'aucun succès anticipé');
  result.next();equal(archived,1,'reçu serveur');equal(h.dialog.hasAttribute('open'),false,'fermeture');
});
test('Archivage : refus serveur et panne ne peuvent ouvrir une confirmation',()=>{
  let writes=0;const h=archivePage({eligibility:()=>of({...allowedElement,archivable:false}),archive:()=>{writes++;return of();}});
  h.component.open();h.component.confirm();equal(writes,0,'aucune mutation');equal(h.dialog.hasAttribute('open'),false,'aucun dialogue');
});
test('Archivage : conflit garde le diagnostic et interdit une nouvelle confirmation',()=>{
  const h=archivePage({eligibility:()=>of({...allowedElement,archivable:true}),archive:()=>throwError(()=>({status:409,error:{message:'Conditions modifiées'}}))});
  h.component.open();h.component.confirm();equal(h.component.error,'Conditions modifiées','motif réel');equal(h.component.verified,false,'nouvelle vérification nécessaire');
});
test('Archivage : réponse tardive ignorée après destruction',()=>{
  const pending=new Subject<DeletionOptions>();const h=archivePage({eligibility:()=>pending});
  h.component.open();h.fixture.destroy();pending.next({...allowedElement,archivable:true});equal(h.dialog.hasAttribute('open'),false,'pas de dialogue tardif');
});

test('Menu : Catalogues conserve sa route Robot',()=>{
  const entry=TEST_PLATFORM_NAVIGATION.find(item=>item.route==='/robot-catalog');
  equal(entry?.label,'Catalogues','libellé générique');equal(entry?.enabled,true,'navigation conservée');
});
test('Projets : seul Robot Framework est proposé et sélectionné à la création',async()=>{
  const h=projectsPage();h.component.newProject();h.fixture.detectChanges();await h.fixture.whenStable();h.fixture.detectChanges();
  const select=h.root.querySelector<HTMLSelectElement>('select[name=testEngine]');assert(select,'champ moteur');
  equal(select.value,'ROBOT_FRAMEWORK','valeur par défaut');equal(select.options.length,1,'aucun moteur non pris en charge');
  equal(select.options[0].text,'Robot Framework','libellé');
  h.component.onProjectNameChange('Projet moteur');h.component.saveProject();
  equal((h.writes[0].payload as TestProject).testEngine,'ROBOT_FRAMEWORK','valeur dans la requête de création');
});
test('Projets : moteur historique lisible dans les détails et immuable dans le formulaire',async()=>{
  const h=projectsPage();h.component.editProject({...project,testEngine:'ROBOT_FRAMEWORK'});h.fixture.detectChanges();
  assert(h.root.textContent?.includes('Moteur de tests : Robot Framework'),'moteur dans les détails');
  h.component.startEditing();h.fixture.detectChanges();await h.fixture.whenStable();h.fixture.detectChanges();
  assert(!h.root.querySelector('select[name=testEngine]'),'pas de sélecteur en édition');
  const input=h.root.querySelector<HTMLInputElement>('input[name=testEngineReadOnly]');assert(input?.readOnly,'champ lecture seule');
  equal(input.value,'Robot Framework','valeur réelle');h.component.saveProject();
  equal((h.writes[0].payload as TestProject).testEngine,'ROBOT_FRAMEWORK','moteur conservé à la sauvegarde');
});
test('Projets REST : moteur transmis et valeur par défaut compatible avec les anciens clients',()=>{
  const bodies:any[]=[];
  TestBed.configureTestingModule({providers:[{provide:HttpClient,useValue:{post:(_url:string,body:any)=>{bodies.push(body);return of(project);}}}]});
  const api=new TestProjectService(TestBed.inject(HttpClient));
  api.getAdminToken=()=> 'test-admin';
  const payload={technicalKey:'test-engine',name:'Test',description:null,applicationType:'WEB',active:true,projectRevision:1};
  api.createProject(payload).subscribe();api.createProject({...payload,testEngine:'ROBOT_FRAMEWORK'}).subscribe();
  equal(bodies.length,2,'deux créations explicites');for(const body of bodies) equal(body.testEngine,'ROBOT_FRAMEWORK','contrat REST');
});
test('Projets : liste dynamique, chargement et libellé fourni par API',async()=>{
  const pending=new Subject<{code:string;label:string}[]>(); let calls=0;
  const h=projectsPage([], {listTestEngines:()=>{calls++;return pending;}});
  h.component.newProject();h.component.onProjectNameChange('Moteur dynamique');h.fixture.detectChanges();await h.fixture.whenStable();h.fixture.detectChanges();
  let select=h.root.querySelector<HTMLSelectElement>('select[name=testEngine]');assert(select?.disabled,'chargement désactive la sélection');
  assert(h.root.textContent?.includes('Chargement des moteurs'),'état de chargement');
  h.component.saveProject();equal(h.writes.length,0,'aucune création avant réponse');
  h.fixture.detectChanges();equal(calls,1,'pas de requête par rendu');
  pending.next([{code:'ROBOT_FRAMEWORK',label:'Robot issu du référentiel'}]);pending.complete();
  h.fixture.detectChanges();await h.fixture.whenStable();h.fixture.detectChanges();
  select=h.root.querySelector<HTMLSelectElement>('select[name=testEngine]');assert(select&&!select.disabled,'select utilisable même avec une seule option');
  equal(select.options.length,1,'une seule option');equal(select.options[0].text,'Robot issu du référentiel','libellé backend');
  equal(select.value,'ROBOT_FRAMEWORK','code technique par défaut');
  h.component.saveProject();equal(h.writes.length,1,'création après réponse');
});
test('Projets : panne du référentiel, nouvelle tentative et absence de repli codé en dur',async()=>{
  let calls=0;const h=projectsPage([], {listTestEngines:()=>++calls===1?throwError(()=>new Error('offline')):of([{code:'ROBOT_FRAMEWORK',label:'Robot Framework'}])});
  h.component.newProject();h.component.onProjectNameChange('Test erreur');h.fixture.detectChanges();await h.fixture.whenStable();h.fixture.detectChanges();
  assert(h.root.textContent?.includes('Impossible de charger les moteurs'),'erreur lisible');
  const select=h.root.querySelector<HTMLSelectElement>('select[name=testEngine]');assert(select?.disabled,'sélection désactivée');equal(select.options.length,0,'pas de liste de repli');
  h.component.saveProject();equal(h.writes.length,0,'aucun POST');
  h.click('Réessayer');equal(calls,2,'nouvelle tentative');equal(h.component.testEnginesError,'','erreur effacée');
  h.component.saveProject();equal(h.writes.length,1,'création après reprise');
});
test('Projets : référentiel vide bloque la création sans masquer les projets existants',()=>{
  const h=projectsPage([project],{listTestEngines:()=>of([])});h.component.newProject();h.fixture.detectChanges();
  assert(h.root.textContent?.includes('Aucun moteur de tests disponible'),'état vide explicite');
  h.component.onProjectNameChange('Vide');h.component.saveProject();equal(h.writes.length,0,'aucun POST');
  h.component.editProject(project);h.component.startEditing();h.component.saveProject();equal(h.writes[0]?.kind,'update','édition existante préservée');
});
test('Projets REST : les moteurs proviennent du bon endpoint',()=>{
  let url='';const expected=[{code:'ROBOT_FRAMEWORK',label:'Robot serveur'}];
  const api=new TestProjectService({get:(path:string)=>{url=path;return of(expected);}} as unknown as HttpClient);
  let actual:unknown;api.listTestEngines().subscribe(value=>actual=value);
  equal(url,'/api/test-projects/test-engines','route du référentiel');equal(actual,expected,'réponse serveur conservée');
});
let failures = 0;
for (const entry of tests) {
  try { TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] }); await entry.run(); console.log(`PASS ${entry.name}`); }
  catch (error) { failures++; console.error(`FAIL ${entry.name}`, error); }
  finally { TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] }); }
}
dom.window.close();
console.log(`UI : ${tests.length} exécutés, ${tests.length - failures} réussis, ${failures} échoués, 0 ignoré`);
if (failures) throw new Error(`${failures} test(s) UI en échec`);
