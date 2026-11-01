import 'zone.js/node';
import '@angular/compiler';
import { SecurityContextService } from '../../core/services/security-context.service';
import { securityContextFixtureProvider } from '../../core/testing/security-context.fixture';
import { JSDOM } from 'jsdom';
import { HttpBackend, HttpClient, HttpErrorResponse, HttpEvent, HttpRequest, HttpResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { BrowserDynamicTestingModule, platformBrowserDynamicTesting } from '@angular/platform-browser-dynamic/testing';
import { BehaviorSubject, Observable, Subscriber, of, throwError } from 'rxjs';
import { ProjectRobotCatalog, RobotCatalogEligibility } from '../../core/models/robot-catalog.models';
import { TestProject } from '../../core/models/project.models';
import { DeletionService, DeletionKey } from '../../shared/ui/deletion.service';
import { RobotCatalogComponent } from './robot-catalog.component';
import { ProjectRobotCatalogService } from '../../core/services/project-robot-catalog.service';
import { ProjectContextService } from '../../core/services/project-context.service';
import { TestProjectService } from '../../core/services/test-project.service';

const dom = new JSDOM('<!doctype html><html><head><base href="/"></head><body></body></html>', { url: 'http://edupilot.test/' });
for (const name of ['window', 'document', 'navigator', 'Node', 'Element', 'HTMLElement', 'HTMLInputElement',
  'HTMLTextAreaElement', 'HTMLSelectElement', 'Event', 'KeyboardEvent', 'MouseEvent', 'Document', 'getComputedStyle'] as const) {
  Object.defineProperty(globalThis, name, { configurable: true, value: dom.window[name] });
}
TestBed.initTestEnvironment(BrowserDynamicTestingModule, platformBrowserDynamicTesting());

const tests: { name: string; run: () => void | Promise<void> }[] = [];
function test(name: string, run: () => void | Promise<void>): void { tests.push({ name, run }); }
function assert(value: unknown, message: string): asserts value { if (!value) throw new Error(message); }
function equal(actual: unknown, expected: unknown, message: string): void {
  assert(Object.is(actual, expected), `${message}: attendu ${String(expected)}, obtenu ${String(actual)}`);
}

const project: TestProject = { id: '00000000-0000-0000-0000-000000000001', name: 'Projet A', technicalKey: 'projet-a', description: null,
  applicationType: 'ANGULAR_SPRING', active: true, robotConfigured: true, projectRevision: 1, configurationVersion: 7 };
const otherProject = { ...project, id: 'project-b', name: 'Projet B' };
const catalog: ProjectRobotCatalog = { projectId: project.id, configurationVersion: 7, state: 'ACTIVE', executionState: 'EXECUTABLE',
  robotConfigured: true, profile: null, resources: [], keywords: [] };
const validation = { projectId: project.id, configurationVersion: 7, valid: true, errors: [], warnings: [], unverifiedChecks: [] };
const eligible: RobotCatalogEligibility = { projectId: project.id, configurationVersion: 7, eligible: true, status: 'ELIGIBLE', message: 'Attestation V4 valide' };
class PendingBackend implements HttpBackend {
  readonly requests: HttpRequest<unknown>[] = [];
  constructor(private readonly design: Partial<RobotCatalogEligibility> | 'network' = {}) {}
  readonly pending: { request: HttpRequest<unknown>; observer: Subscriber<HttpEvent<unknown>>; cancelled: boolean }[] = [];
  handle(request: HttpRequest<unknown>): Observable<HttpEvent<unknown>> {
    this.requests.push(request);
    if (request.url.endsWith('/design-eligibility')) {
      if (this.design === 'network') return throwError(() => new HttpErrorResponse({ status: 503 }));
      return of(new HttpResponse({ status: 200, body: { ...eligible, status: 'DESIGN_READY', message: 'Conception disponible', ...this.design } }));
    }

    return new Observable(observer => {
      const pending = { request, observer, cancelled: false };
      this.pending.push(pending);
      return () => { pending.cancelled = true; };
    });
  }
  respond(index: number, body: unknown, status = 200): void {
    this.pending[index].observer.next(new HttpResponse({ status, body })); this.pending[index].observer.complete();
  }
  fail(index: number, status: number, body: unknown): void {
    this.pending[index].observer.error(new HttpErrorResponse({ status, error: body }));
  }
}
async function settle<T>(fixture: ComponentFixture<T>): Promise<void> {
  await new Promise<void>(resolve => setTimeout(resolve, 0)); fixture.detectChanges();
}
async function harness(design: Partial<RobotCatalogEligibility> | 'network' = {}, deletionAllowed = false) {
  const backend = new PendingBackend(design);
  const api = new ProjectRobotCatalogService(new HttpClient(backend), { getAdminToken: () => '' } as never);
  const context = { projects$: new BehaviorSubject([project, otherProject]), project$: new BehaviorSubject<TestProject | undefined>(project),
    selectProject: (value: TestProject | undefined) => context.project$.next(value) };
  let deletionWrites = 0, deletionReads = 0;
  const deletion = { eligibility: (key: DeletionKey) => { deletionReads++; return of({name:'Élément',token:'stamp',allowed:deletionAllowed,blockers:deletionAllowed ? [] : ['Attestation V4 à conserver.']}); }, delete: () => { deletionWrites++; return of(undefined); } };
  TestBed.configureTestingModule({ imports: [RobotCatalogComponent], providers: [
    { provide: ProjectRobotCatalogService, useValue: api }, { provide: ProjectContextService, useValue: context },
    { provide: DeletionService, useValue: deletion }
  ] });
  const security = TestBed.inject(SecurityContextService);
  security.states$.next(Object.fromEntries([project, otherProject].map(p => [p.id, { loading: false,
    view: { projectId: p.id, authenticationMode: 'LOCAL', userId: 'fixture', roles: [], permissions: [], actions: ['CATALOG_MANAGE'], canCreateProject: false } }])));
  const fixture = TestBed.createComponent(RobotCatalogComponent);
  fixture.detectChanges(); await settle(fixture);
  return { backend, context, fixture, deletionReads: () => deletionReads, deletionWrites: () => deletionWrites, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement };
}
function respondReads(h: Awaited<ReturnType<typeof harness>>, offset = 0, selected = project): void {
  h.backend.respond(offset, { ...catalog, projectId: selected.id });
  h.backend.respond(offset + 1, { ...validation, projectId: selected.id });
  h.backend.respond(offset + 2, []);
}
function readOnly(h: Awaited<ReturnType<typeof harness>>): void {
  assert(h.backend.requests.every(request => request.method === 'GET' && request.url.includes('/robot-catalog')), 'aucune mutation ni appel externe');
}

test('ACTIVE reste distinct de NON_EXECUTABLE après expiration V4 reçue en HTTP 409', async () => {
  const h = await harness(); respondReads(h);
  equal(h.backend.pending[3].request.url, `/api/test-projects/${project.id}/robot-catalog/eligibility`, 'endpoint existant');
  h.backend.fail(3, 409, { ...eligible, eligible: false, status: 'CATALOG_CERTIFICATION_EXPIRED', message: 'La certification V4 est expirée' });
  await settle(h.fixture);
  equal(h.component.catalog?.state, 'ACTIVE', 'activation conservée');
  equal(h.component.generationState, 'NON_EXECUTABLE', 'ancienne valeur EXECUTABLE ignorée');
  assert(h.component.designAvailable, 'conception disponible indépendamment de V4');
  assert(h.element.textContent?.includes('Conception disponible') && h.element.textContent.includes('Certification physique expirée'), 'états distincts affichés');
  assert(h.backend.requests.some(r => r.url.endsWith('/design-eligibility')), 'GET logique séparé');
  assert(h.element.textContent?.includes('CATALOG_CERTIFICATION_EXPIRED'), 'motif précis visible');
  readOnly(h); h.fixture.destroy();
});

test('V4 admissible affiche EXECUTABLE puis une actualisation reflète son expiration sans recertification', async () => {
  const h = await harness(); respondReads(h); h.backend.respond(3, eligible); await settle(h.fixture);
  equal(h.component.generationState, 'EXECUTABLE', 'certification courante');
  h.component.reload(); h.fixture.detectChanges();
  equal(h.component.eligibility, undefined, 'ancien diagnostic effacé pendant le chargement');
  respondReads(h, 4); h.backend.fail(7, 409, { ...eligible, eligible: false, status: 'CATALOG_CERTIFICATION_EXPIRED', message: 'Expirée' });
  await settle(h.fixture); equal(h.component.generationState, 'NON_EXECUTABLE', 'expiration prise en compte');
  readOnly(h); h.fixture.destroy();
});

for (const response of ['network', 'version', 'project', 'invalid'] as const) {
  test(`ne déclare pas EXECUTABLE avec un diagnostic ${response}`, async () => {
    const h = await harness(); respondReads(h);
    if (response === 'network') h.backend.fail(3, 503, { code: 'UNAVAILABLE' });
    else h.backend.respond(3, { ...eligible,
      ...(response === 'version' ? { configurationVersion: 8 } : response === 'project' ? { projectId: otherProject.id }
        : { eligible: false, status: 'CATALOG_ATTESTATION_INVALID', message: 'Attestation invalide' }) });
    await settle(h.fixture);
    equal(h.component.catalog?.state, 'ACTIVE', 'catalogue encore consultable');
    equal(h.component.generationState, 'NON_EXECUTABLE', 'aucune admissibilité supposée');
    assert(h.element.textContent?.includes(response === 'invalid' ? 'CATALOG_ATTESTATION_INVALID' : 'Admissibilité V4 non vérifiée'), 'diagnostic visible');
    readOnly(h); h.fixture.destroy();
  });
}

test('un changement de projet annule la lecture précédente et efface son admissibilité', async () => {
  const h = await harness(); respondReads(h); h.backend.respond(3, eligible); await settle(h.fixture);
  h.component.reload(); h.component.changeProject(otherProject.id); h.fixture.detectChanges();
  assert(h.backend.pending[7].cancelled, 'lecture précédente annulée');
  equal(h.component.eligibility, undefined, 'admissibilité du projet A effacée');
  respondReads(h, 8, otherProject);
  h.backend.respond(11, { ...eligible, projectId: otherProject.id, eligible: false, status: 'CATALOG_CERTIFICATION_MISSING' });
  await settle(h.fixture);
  equal(h.component.generationState, 'NON_EXECUTABLE', 'projet B bloqué');
  readOnly(h); h.fixture.destroy();
});

test('préparation multiprojet cible uniquement le projet sélectionné avec autorisation locale', async () => {
  const h = await harness(); respondReads(h); h.backend.respond(3, eligible); await settle(h.fixture);
  h.context.project$.next(otherProject); await settle(h.fixture);
  respondReads(h, 4, otherProject); h.backend.respond(7, { ...eligible, projectId: otherProject.id }); await settle(h.fixture);
  assert(h.component.canPrepareLocal, 'réparation locale disponible sur le nouveau projet');
  h.component.prepareLocalCatalog();
  equal(h.backend.pending[8].request.url, `/api/test-projects/${otherProject.id}/robot-catalog/prepare-local`, 'projet B uniquement');
  equal(h.backend.pending[8].request.method, 'POST', 'action explicite');
  h.fixture.destroy();
});

test('préparation locale masquée en mode partagé et sans permission', async () => {
  const h = await harness(); respondReads(h); h.backend.respond(3, eligible); await settle(h.fixture);
  const security = TestBed.inject(SecurityContextService);
  const local = security.states$.value[project.id].view!;
  security.states$.next({ [project.id]: { loading: false, view: { ...local, authenticationMode: 'SHARED' } } });
  h.fixture.detectChanges();
  assert(!h.element.querySelector('.local-preparation'), 'mode partagé sans action locale');
  h.component.prepareLocalCatalog();
  equal(h.backend.pending.filter(p => p.request.method === 'POST').length, 0, 'aucun appel en mode partagé');
  security.states$.next({ [project.id]: { loading: false, view: local } });
  security.can = () => false;
  h.fixture.detectChanges();
  assert(!h.component.canPrepareLocal, 'permission absente refusée');
  h.component.prepareLocalCatalog();
  equal(h.backend.pending.filter(p => p.request.method === 'POST').length, 0, 'aucun appel sans permission');
  security.states$.next({}); h.fixture.detectChanges();
  assert(!h.component.canPrepareLocal, 'contexte absent refusé');
  h.fixture.destroy();
});

for (const code of ['RUNNER_UNAVAILABLE', 'RUNNER_TIMEOUT', 'RUNNER_HTTP_5XX', 'ATTESTATION_INVALID']) {
  test(`préparation explicite bloquée : ${code}`, async () => {
    const h = await harness(); respondReads(h); h.backend.respond(3, eligible); await settle(h.fixture);
    h.component.prepareLocalCatalog();
    equal(h.backend.pending[4].request.method, 'POST', 'préparation uniquement au clic');
    h.backend.respond(4, { projectId: project.id, configurationVersion: 7, status: 'BLOCKED', alreadyReady: false,
      steps: [], blockedCode: code, blockedMessage: 'Diagnostic original', catalog, validation });
    respondReads(h, 5); h.backend.respond(8, eligible); await settle(h.fixture);
    assert(h.element.textContent?.includes(code), 'code technique conservé');
    if (code.startsWith('RUNNER_')) {
      assert(h.element.textContent?.includes('nécessite un Runner accessible'), 'action expliquée');
      assert(h.element.textContent?.includes('Si le Runner est volontairement désactivé'), 'désactivation seulement conditionnelle');
    } else assert(h.element.textContent?.includes('Diagnostic original'), 'autres refus inchangés');
    equal(h.backend.pending.filter(({ request }) => request.method === 'POST').length, 1, 'aucune relance automatique');
    h.fixture.destroy();
  });
}

for (const design of ['network', { eligible: false, status: 'CATALOG_VALIDATION_OBSOLETE', message: 'Validation logique obsolète' }, { configurationVersion: 99 }] as const) {
  test(`refuse de supposer la conception disponible : ${JSON.stringify(design)}`, async () => {
    const h = await harness(design); respondReads(h); h.backend.respond(3, eligible); await settle(h.fixture);
    assert(!h.component.designAvailable, 'aucun état logique déduit de V4');
    if (typeof design === 'object' && 'status' in design && typeof design.status === 'string') assert(h.element.textContent?.includes(design.status), 'diagnostic logique précis');
    readOnly(h); h.fixture.destroy();
  });
}

test('échec de lecture catalogue : erreur visible et chargement terminé', async () => {
  const h = await harness(); h.backend.fail(0, 503, { code: 'CATALOG_UNAVAILABLE', message: 'Catalogue indisponible' }); await settle(h.fixture);
  equal(h.component.loading, false, 'chargement arrêté');
  assert(h.element.querySelector('[role="alert"]'), 'erreur accessible même sans catalogue');
  assert(!h.element.textContent?.includes('Chargement du catalogue…'), 'aucun chargement perpétuel');
  readOnly(h); h.fixture.destroy();
});
test('sélecteur catalogue affiche le projet courant après création des options', async () => {
  const h = await harness(); await h.fixture.whenStable(); h.fixture.detectChanges();
  equal((h.element.querySelector('#catalog-project') as HTMLSelectElement).value, project.id, 'projet sélectionné affiché');
  readOnly(h); h.fixture.destroy();
});


async function populatedCatalog(deletionAllowed = false) {
  const h = await harness({}, deletionAllowed);
  const resource = { id: 'resource-secret-id', displayName: 'Navigation approuvée', associated: true, associationActive: true, registryActive: true,
    technicalKey: 'navigation', relativePath: 'approved/navigation.resource', sha256: 'a'.repeat(64), physicalVerifiedAt: '2026-10-30T00:00:00Z', importOrder: 0 };
  const keyword = { id: 'keyword-secret-id', resourceId: resource.id, name: 'Vérifier les cours', normalizedName: 'verifier les cours', businessDescription: 'Contrôler la liste pédagogique', active: true, displayOrder: 0,
    arguments: [{ id: 'argument-id', name: 'Route', position: 0, required: true as const, type: 'ROUTE' as const, maxLength: 120, allowedValues: ['/cours'] }] };
  h.backend.respond(0, { ...catalog, resources: [resource], keywords: [keyword, { ...keyword, id: 'inactive-id', name: 'Ancienne action', active: false, businessDescription: null }] });
  h.backend.respond(1, validation); h.backend.respond(2, [resource]); h.backend.respond(3, eligible); await settle(h.fixture);
  return { ...h, resource, keyword };
}

test('navigation des deux catalogues : capacités réelles et connaissances explicitement indisponibles', async () => {
  const h = await populatedCatalog();
  equal(h.element.querySelectorAll('.capability-card').length, 2, 'les définitions V4 restent consultables, même inactives');
  assert(h.element.querySelector('.catalog-dashboard')?.textContent?.includes('1Mots-clés certifiés'), 'seul le mot-clé actif est compté');
  const buttons = [...h.element.querySelectorAll<HTMLButtonElement>('.catalog-tabs button')];
  buttons[1].click(); await settle(h.fixture);
  equal(buttons[1].getAttribute('aria-pressed'), 'true', 'onglet sélectionné');
  assert(h.element.querySelector('.knowledge-panel')?.textContent?.includes('non disponible'), 'absence API explicite');
  equal(h.element.querySelectorAll('.capability-card').length, 0, 'aucune duplication V4 dans les connaissances');
  equal((h.element.querySelector('input[type=search]') as HTMLInputElement).disabled, true, 'pas de recherche fictive');
  buttons[0].click(); h.fixture.detectChanges(); equal(h.element.querySelectorAll('.capability-card').length, 2, 'retour au catalogue');
  readOnly(h); h.fixture.destroy();
});

test('recherche locale réelle : accents, description, état, ressource et résumé des filtres', async () => {
  const h = await populatedCatalog();
  const input = h.element.querySelector('input[type=search]') as HTMLInputElement;
  input.value = 'pedagogique'; input.dispatchEvent(new dom.window.Event('input', { bubbles: true })); h.fixture.detectChanges();
  equal(h.element.querySelectorAll('.capability-card').length, 1, 'description et accents recherchables');
  assert(h.element.querySelector('.catalog-filters summary')?.textContent?.includes('pedagogique'), 'résumé de recherche');
  equal((h.element.querySelector('.catalog-filters') as HTMLDetailsElement).open, false, 'filtres repliés');
  h.component.statusFilter = 'inactive'; h.fixture.detectChanges(); equal(h.element.querySelectorAll('.capability-card').length, 0, 'combinaison des filtres');
  assert(h.element.textContent?.includes('Aucune capacité pour cette recherche'), 'état vide');
  h.component.resetFilters(); h.component.resourceFilter = 'resource-secret-id'; h.fixture.detectChanges();
  equal(h.element.querySelectorAll('.capability-card').length, 2, 'filtre de ressource sur les données existantes');
  h.component.resourceFilter = 'missing'; h.fixture.detectChanges(); equal(h.element.querySelectorAll('.capability-card').length, 0, 'pas de résultat inventé');
  readOnly(h); h.fixture.destroy();
});

test('détail BA, paramètres et techniques repliées sans exposer les empreintes dans les cartes', async () => {
  const h = await populatedCatalog();
  const card = h.element.querySelector('.capability-card') as HTMLButtonElement;
  assert(!card.textContent?.includes(h.keyword.id) && !card.textContent?.includes(h.resource.sha256), 'aucun identifiant ou SHA dans la liste');
  card.click(); h.fixture.detectChanges();
  const detail = h.element.querySelector('.capability-detail')!;
  assert(detail.textContent?.includes('Présentation') && detail.textContent?.includes('Paramètres') && detail.textContent?.includes('Certification'), 'sections métier');
  assert(detail.textContent?.includes('obligatoire') && detail.textContent?.includes('/cours'), 'paramètres et valeurs réelles');
  const technical = detail.querySelector('details')!;
  equal(technical.open, false, 'technique fermée par défaut'); assert(technical.textContent?.includes(h.resource.sha256), 'empreinte accessible à la demande');
  const edit = [...detail.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent?.trim() === 'Modifier')!;
  edit.click(); h.fixture.detectChanges();
  equal(h.component.keywordDraft?.id, h.keyword.id, 'édition de la bonne définition'); equal(h.component.tab, 'keywords', 'éditeur existant sélectionné');
  equal((h.element.querySelector('.catalog-administration') as HTMLDetailsElement).open, true, 'administration ouverte à la demande');
  readOnly(h); h.fixture.destroy();
});

test('nouveau mot-clé : formulaire et gardes administratives conservés', async () => {
  const h = await populatedCatalog(); h.component.newKeyword(); h.fixture.detectChanges();
  assert(h.element.querySelector('input[name=keywordName]') && h.element.querySelector('select[name=keywordResource]'), 'éditeur conservé');
  h.component.addArgument(); h.fixture.detectChanges(); assert(h.element.querySelector('.argument label input') && h.component.keywordDraft?.arguments.length === 1, 'arguments conservés');
  let confirmations = 0;
  const previousConfirm = globalThis.confirm;
  globalThis.confirm = () => { confirmations++; return true; };
  try { h.component.saveKeyword(); } finally { globalThis.confirm = previousConfirm; }
  h.fixture.detectChanges();
  equal(confirmations, 1, 'confirmation du changement du catalogue actif conservée');
  const mutation = h.backend.pending.length - 1;
  equal(h.backend.pending[mutation].request.method, 'POST', 'autorisation décidée côté serveur');
  h.backend.fail(mutation, 403, {code:'PROJECT_PERMISSION_DENIED',message:'Droits insuffisants.'});
  h.fixture.detectChanges();
  assert(h.element.textContent?.includes('Droits insuffisants'), 'refus serveur conservé');
  equal(h.backend.requests.filter(request => request.method !== 'GET').length, 1, 'une seule tentative, aucun retry ou bootstrap');
  h.fixture.destroy();
});

test('certification non confirmée : aucun compteur certifié ni assimilation actif/certifié', async () => {
  const h = await populatedCatalog(); h.component.eligibility = undefined; h.fixture.detectChanges();
  assert(!h.element.querySelector('.catalog-dashboard')?.textContent?.includes('Mots-clés certifiés'), 'compteur non prouvé masqué');
  assert(h.element.querySelector('.capability-list')?.textContent?.includes('CERTIFICATION NON CONFIRMÉE'), 'actif ne suffit pas');
  h.component.validation = { ...validation, configurationVersion: 8 }; h.fixture.detectChanges();
  assert(!h.element.querySelector('.catalog-dashboard')?.textContent?.includes('Éléments à examiner'), 'rapport obsolète non utilisé');
  readOnly(h); h.fixture.destroy();
});

test('changement de projet : détail et filtres nettoyés, ancienne lecture annulée', async () => {
  const h = await populatedCatalog(); h.component.selectKeyword(h.keyword); h.component.search = 'cours'; h.component.resourceFilter = h.resource.id;
  h.component.changeProject(otherProject.id); h.fixture.detectChanges();
  equal(h.component.selectedKeyword, undefined, 'ancienne sélection effacée'); equal(h.component.search, '', 'recherche réinitialisée'); equal(h.component.resourceFilter, '', 'ressource ancien projet retirée');
  assert(!h.element.querySelector('.capability-detail'), 'aucun détail de l’autre projet');
  assert(h.element.textContent?.includes('Chargement du catalogue'), 'chargement explicite');
  readOnly(h); h.fixture.destroy();
});

test('corbeilles catalogue : motifs backend, argument persistant et pas de boutons imbriqués', async () => {
  const h=await populatedCatalog();equal(h.element.querySelectorAll('.capability-item app-delete-icon').length,2,'deux mots-clés');
  const trash=h.element.querySelector('.capability-item .trash-action') as HTMLButtonElement;equal(trash.getAttribute('aria-disabled'),'true','attestation protégée');
  trash.click();h.fixture.detectChanges();assert(h.element.querySelector('[role=tooltip]')?.textContent?.includes('Attestation V4 à conserver.'),'raison réelle');
  assert(!h.element.querySelector('dialog[open]'),'aucune confirmation');equal(h.deletionWrites(),0,'aucune mutation');
  (h.element.querySelector('.capability-card') as HTMLButtonElement).click();h.fixture.detectChanges();
  equal(h.element.querySelectorAll('.capability-detail li app-delete-icon').length,1,'argument persistant couvert');assert(!h.element.querySelector('button app-delete-icon'),'boutons indépendants');
  const reads=h.deletionReads();h.fixture.detectChanges();h.fixture.detectChanges();equal(h.deletionReads(),reads,'aucune requête par rendu');h.fixture.destroy();
});
test('suppression catalogue confirmée : liste relue, détails fermés, filtres et projet conservés', async () => {
  const h=await populatedCatalog(true);h.component.search='cours';h.component.statusFilter='active';h.component.selectKeyword(h.keyword);h.fixture.detectChanges();
  (h.element.querySelector('.capability-item .trash-action') as HTMLButtonElement).click();h.fixture.detectChanges();
  const dialog=h.element.querySelector('dialog[open]')!;assert(dialog,'confirmation après revérification');
  const input=dialog.querySelector('input') as HTMLInputElement;input.value='Élément';input.dispatchEvent(new dom.window.Event('input',{bubbles:true}));h.fixture.detectChanges();
  [...dialog.querySelectorAll<HTMLButtonElement>('button')].find(button=>button.textContent?.trim()==='Supprimer définitivement')!.click();h.fixture.detectChanges();
  equal(h.deletionWrites(),1,'suppression confirmée une fois');equal(h.component.selectedKeyword,undefined,'détails fermés');equal(h.component.search,'cours','recherche conservée');equal(h.component.statusFilter,'active','statut conservé');equal(h.context.project$.value?.id,project.id,'contexte conservé');assert(h.backend.requests.filter(r=>r.url.endsWith('/robot-catalog')).length>=2,'catalogue relu');h.fixture.destroy();
});

let failures = 0;
for (const { name, run } of tests) {
  try { TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] }); await run(); console.log(`PASS ${name}`); }
  catch (error) { failures++; console.error(`FAIL ${name}`, error); }
  finally { TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] }); }
}
dom.window.close();
console.log(`Catalogue V4 : ${tests.length} exécutés, ${tests.length - failures} réussis, ${failures} échoués`);
if (failures) throw new Error(`${failures} test(s) en échec`);
