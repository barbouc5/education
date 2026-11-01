import 'zone.js/node';
import '@angular/compiler';
import { securityContextFixtureProvider } from '../../core/testing/security-context.fixture';
import { JSDOM } from 'jsdom';
import { HttpBackend, HttpClient, HttpErrorResponse, HttpEvent, HttpRequest, HttpResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { BrowserDynamicTestingModule, platformBrowserDynamicTesting } from '@angular/platform-browser-dynamic/testing';
import { Observable, Subscriber } from 'rxjs';
import { DeterministicCapability, DeterministicCapabilitiesResponse, DeterministicPreviewReceipt } from '../../core/models/deterministic-scenario.models';
import { TestProject } from '../../core/models/project.models';
import { DeterministicScenarioFormComponent } from './deterministic-scenario-form.component';
import { DeterministicScenarioApiService } from '../../core/services/deterministic-scenario-api.service';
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

const project: TestProject = { id: 'project-a', name: 'Projet A', technicalKey: 'projet-a', description: null,
  applicationType: 'ANGULAR_SPRING', active: true, robotConfigured: true, projectRevision: 1, configurationVersion: 7 };
const otherProject: TestProject = { ...project, id: 'project-b', name: 'Projet B', configurationVersion: 3 };
const routeCapability: DeterministicCapability = { id: 'NAVIGATION', label: 'Ouvrir une page', description: 'Naviguer vers une page autorisée',
  parameters: [{ id: 'route', label: 'Page', type: 'ROUTE', required: true, maxLength: 32, allowedValues: ['/commandes'] }] };
const titleCapability: DeterministicCapability = { id: 'PAGE_TITLE_VERIFICATION', label: 'Vérifier le titre', description: 'Comparer le titre affiché',
  parameters: [{ id: 'expectedTitle', label: 'Titre attendu', type: 'TEXT', required: true, maxLength: 120, allowedValues: [] }] };
const shellCapability: DeterministicCapability = { id: 'SHELL_VERIFICATION', label: 'Vérifier le shell', description: 'Contrôler le shell EduPilot', parameters: [] };
function capabilities(projectId = project.id, values: DeterministicCapability[] = [routeCapability, titleCapability, shellCapability]): DeterministicCapabilitiesResponse {
  return { projectId, catalogConfigurationVersion: projectId === project.id ? 7 : 3, registryVersion: 'registry-v1', capabilities: values };
}
function preview(projectId = project.id, id = 'preview-a'): DeterministicPreviewReceipt {
  return { previewId: id, expiresAt: new Date(Date.now() + 60_000).toISOString(), projectId, generationMode: 'DETERMINISTIC',
    validation: { status: 'VALID', diagnostics: [] }, diagnostics: [], assembly: {
      projectId, catalogConfigurationVersion: projectId === project.id ? 7 : 3, registryVersion: 'registry-v1', mappingRulesetVersion: 'rules-v1',
      status: 'ASSEMBLED', plan: { schemaVersion: '1.0', name: 'Vérifier les commandes', steps: [{ keyword: 'Ouvrir une page', arguments: ['/commandes'] }] },
      traces: [], diagnostics: []
    } };
}

const requests: HttpRequest<unknown>[] = [];
class PendingBackend implements HttpBackend {
  readonly pending: { request: HttpRequest<unknown>; observer: Subscriber<HttpEvent<unknown>>; cancelled: boolean }[] = [];
  handle(request: HttpRequest<unknown>): Observable<HttpEvent<unknown>> {
    requests.push(request);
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
async function harness(initialProject: TestProject | undefined = project) {
  const backend = new PendingBackend();
  const api = new DeterministicScenarioApiService(new HttpClient(backend));
  TestBed.configureTestingModule({ imports: [DeterministicScenarioFormComponent], providers: [
    { provide: DeterministicScenarioApiService, useValue: api },
    { provide: TestProjectService, useValue: { getAdminToken: () => 'local-token' } }
  ] });
  const fixture = TestBed.createComponent(DeterministicScenarioFormComponent);
  if (initialProject) fixture.componentRef.setInput('project', initialProject);
  fixture.detectChanges(); await settle(fixture);
  const component = fixture.componentInstance;
  return { backend, fixture, component, element: fixture.nativeElement as HTMLElement };
}
function makeDefinition(h: Awaited<ReturnType<typeof harness>>): void {
  const c = h.component;
  c.name = 'Vérifier les commandes'; c.description = 'Contrôle du parcours commandes';
  c.setCapability(0, 'NAVIGATION'); c.setParameter(0, routeCapability.parameters[0], '/commandes');
  c.addStep(); c.setCapability(1, 'PAGE_TITLE_VERIFICATION'); c.setParameter(1, titleCapability.parameters[0], 'Commandes');
}

test('charge un catalogue partiel par projet et propose uniquement les routes reçues du serveur', async () => {
  const h = await harness();
  equal(h.backend.pending[0].request.method, 'GET', 'découverte GET');
  equal(h.backend.pending[0].request.url, '/api/test-projects/project-a/deterministic-capabilities', 'URL de découverte');
  equal(h.backend.pending[0].request.headers.get('X-EduPilot-Admin-Token'), null, 'aucun jeton navigateur');
  h.backend.respond(0, capabilities(project.id, [routeCapability, shellCapability])); await settle(h.fixture);
  assert(h.element.textContent?.includes('Ouvrir une page'), 'capacité partielle visible');
  assert(!h.element.textContent?.includes('Vérifier le titre'), 'capacité absente non inventée');
  h.component.setCapability(0, 'NAVIGATION'); h.fixture.detectChanges();
  const routeSelect = h.element.querySelector<HTMLSelectElement>('#parameter-0-route');
  assert(routeSelect, 'sélecteur de route rendu pour la capacité NAVIGATION');
  equal(routeSelect.options.length, 2, 'seule la valeur de route renvoyée est proposée');
  equal(routeSelect.options[1].value, '/commandes', 'route personnalisée du catalogue');
  h.fixture.destroy();
});

test('valide les champs et conserve l’ordre après ajout, suppression et déplacement', async () => {
  const h = await harness(); h.backend.respond(0, capabilities()); await settle(h.fixture);
  assert(!h.component.canRequestPreview, 'formulaire incomplet refusé');
  assert(h.component.formErrors.some(message => message.includes('vérification')), 'vérification requise');
  makeDefinition(h); h.component.moveStep(1, -1);
  equal(h.component.steps[0].capability, 'PAGE_TITLE_VERIFICATION', 'déplacement en première position');
  h.component.moveStep(0, 1);
  equal(h.component.steps[0].capability, 'NAVIGATION', 'ordre restauré');
  h.component.removeStep(1); assert(!h.component.canRequestPreview, 'suppression de la vérification invalide la forme');
  h.component.addStep(); h.component.setCapability(1, 'SHELL_VERIFICATION');
  assert(h.component.canRequestPreview, 'forme valide avec vérification shell');
  h.component.requestPreview();
  const request = h.backend.pending[1].request;
  equal(request.method, 'POST', 'POST Preview explicite');
  equal(request.url, '/api/test-projects/project-a/deterministic-previews', 'endpoint Preview exact');
  const body = request.body as { name: string; steps: { capability: string; parameters: Record<string, string> }[] };
  equal(body.steps.map(step => step.capability).join(','), 'NAVIGATION,SHELL_VERIFICATION', 'ordre envoyé inchangé');
  equal(body.steps[0].parameters.route, '/commandes', 'route serveur');
  assert(!('robotPlan' in body) && !('keyword' in body), 'aucun plan ni mot-clé autoritaire envoyé');
  h.fixture.destroy();
});

test('affiche une Preview, l’invalide à chaque modification et exige confirmation avant le DRAFT', async () => {
  const h = await harness(); h.backend.respond(0, capabilities()); await settle(h.fixture); makeDefinition(h);
  h.component.requestPreview(); h.backend.respond(1, preview()); await settle(h.fixture);
  assert(h.component.preview, 'Preview présente');
  assert(h.element.textContent?.includes('Expiration serveur'), 'expiration réelle affichée');
  assert(h.element.textContent?.includes('Plan technique assemblé'), 'aperçu technique accessible');
  h.component.setParameter(0, routeCapability.parameters[0], '/commandes');
  equal(h.component.preview, undefined, 'toute édition invalide la Preview précédente');
  equal(h.component.draftConfirmed, false, 'la confirmation précédente est réinitialisée');

  h.component.requestPreview(); h.backend.respond(2, preview()); await settle(h.fixture);
  h.component.createDraft(); equal(h.backend.pending.length, 3, 'aucune création avant confirmation');
  h.component.draftConfirmed = true; h.fixture.detectChanges(); h.component.createDraft();
  const draftRequest = h.backend.pending[3].request;
  equal(draftRequest.method, 'POST', 'création DRAFT explicite');
  equal(draftRequest.url, '/api/test-projects/project-a/scenarios/from-deterministic-preview', 'endpoint DRAFT exact');
  equal(Object.keys(draftRequest.body as object).sort().join(','), 'businessDescription,businessName,previewId', 'requête DRAFT en allowlist');
  assert(!JSON.stringify(draftRequest.body).includes('robotPlan'), 'aucun plan fourni par Angular');
  h.backend.respond(3, { scenarioId: 'scenario-a', versionId: 'version-a', versionNumber: 1, publicationStatus: 'DRAFT' }, 201);
  await settle(h.fixture);
  equal(h.component.draftReceipt?.versionId, 'version-a', 'reçu versionné rendu');
  equal(h.backend.pending.length, 4, 'aucun appel de publication ou d’exécution automatique');
  h.fixture.destroy();
});

test('un changement de projet ignore la réponse tardive des capacités précédentes', async () => {
  const h = await harness();
  const originalRequest = h.backend.pending[0];
  h.fixture.componentRef.setInput('project', otherProject); h.fixture.detectChanges();
  equal(originalRequest.cancelled, true, 'requête ancienne annulée');
  h.backend.respond(1, capabilities(otherProject.id, [shellCapability])); await settle(h.fixture);
  h.backend.respond(0, capabilities(project.id, [routeCapability])); await settle(h.fixture);
  equal(h.component.capabilities.map(value => value.id).join(','), 'SHELL_VERIFICATION', 'catalogue du projet B conservé');
  equal(h.component.preview, undefined, 'aucune Preview interprojet');
  h.fixture.destroy();
});

test('un changement de projet pendant la Preview efface la réponse et interdit son usage pour le nouveau projet', async () => {
  const h = await harness(); h.backend.respond(0, capabilities()); await settle(h.fixture); makeDefinition(h);
  h.component.requestPreview();
  const pendingPreview = h.backend.pending[1];
  h.fixture.componentRef.setInput('project', otherProject); h.fixture.detectChanges();
  equal(pendingPreview.cancelled, true, 'POST de l’ancien projet annulé côté client');
  h.backend.respond(1, preview(project.id, 'preview-old'));
  equal(h.component.preview, undefined, 'aucune Preview de projet A réutilisable sous projet B');
  equal(h.component.steps[0].capability, '', 'le formulaire est réinitialisé au changement de projet');
  h.fixture.destroy();
});

test('les erreurs serveur de découverte et de Preview restent visibles', async () => {
  const h = await harness();
  h.backend.fail(0, 409, { code: 'PROJECT_ROBOT_CATALOG_UNAVAILABLE', message: 'Catalogue certifié indisponible' }); await settle(h.fixture);
  equal(h.component.capabilityErrorCode, 'PROJECT_ROBOT_CATALOG_UNAVAILABLE', 'code serveur conservé');
  assert(h.element.textContent?.includes('Catalogue certifié indisponible'), 'diagnostic serveur visible');
  h.fixture.destroy();
});

test('une erreur HTTP de génération conserve son diagnostic et ne produit aucun DRAFT', async () => {
  const h = await harness(); h.backend.respond(0, capabilities()); await settle(h.fixture); makeDefinition(h);
  h.component.requestPreview();
  h.backend.fail(1, 422, { code: 'DETERMINISTIC_MAPPING_REJECTED', message: 'Une action ne peut pas être associée au catalogue.' });
  await settle(h.fixture);
  equal(h.component.preview, undefined, 'aucun résultat fabriqué en erreur');
  equal(h.component.previewErrorCode, 'DETERMINISTIC_MAPPING_REJECTED', 'code serveur conservé');
  assert(h.element.textContent?.includes('Une action ne peut pas être associée au catalogue.'), 'diagnostic serveur affiché');
  equal(h.backend.pending.length, 2, 'aucun DRAFT après erreur de Preview');
  h.fixture.destroy();
});

for (const status of ['CATALOG_VALIDATION_OBSOLETE', 'CATALOG_DESIGN_DISABLED', 'CATALOG_CERTIFICATION_EXPIRED', 'CATALOG_ATTESTATION_INVALID', 'CATALOG_PHYSICAL_PROOF_MISMATCH']) {
  test(`affiche le diagnostic précis ${status} sans préparer automatiquement le catalogue`, async () => {
    const h = await harness();
    h.backend.fail(0, 409, { code: 'PROJECT_ROBOT_CATALOG_UNAVAILABLE', message: 'Catalogue certifié indisponible', catalogEligibilityStatus: status });
    await settle(h.fixture);
    assert(h.element.textContent?.includes(status), 'statut précis affiché');
    equal(h.component.capabilityErrorCode, 'PROJECT_ROBOT_CATALOG_UNAVAILABLE', 'code principal conservé');
    if (status === 'CATALOG_CERTIFICATION_EXPIRED') assert(h.element.textContent?.includes('a expiré'), 'expiration expliquée');
    if (status === 'CATALOG_VALIDATION_OBSOLETE') assert(h.element.textContent?.includes('sans Runner'), 'validation logique explicite sans certification physique');
    equal(h.backend.pending.length, 1, 'seule la découverte est appelée');
    assert(!h.component.canRequestPreview, 'génération bloquée');
    h.fixture.destroy();
  });
}

test('conserve un éventuel diagnostic V4 historique au DRAFT sans réessai ni recertification', async () => {
  const h = await harness(); h.backend.respond(0, capabilities()); await settle(h.fixture); makeDefinition(h);
  h.component.requestPreview(); h.backend.respond(1, preview()); await settle(h.fixture);
  h.component.draftConfirmed = true; h.component.createDraft();
  h.backend.fail(2, 409, { code: 'PROJECT_ROBOT_CATALOG_UNAVAILABLE', message: 'Catalogue certifié indisponible', catalogEligibilityStatus: 'CATALOG_CERTIFICATION_EXPIRED' });
  await settle(h.fixture);
  assert(h.element.textContent?.includes('CATALOG_CERTIFICATION_EXPIRED'), 'expiration visible à la création');
  equal(h.component.draftReceipt, undefined, 'aucun DRAFT inventé');
  equal(h.backend.pending.length, 3, 'aucun appel supplémentaire');
  h.fixture.destroy();
});

let failures = 0;
for (const { name, run } of tests) {
  try { TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] }); await run(); console.log(`PASS ${name}`); }
  catch (error) { failures++; console.error(`FAIL ${name}`, error); }
  finally { TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] }); }
}
dom.window.close();
console.log(`P3.6 déterministe : ${tests.length} exécutés, ${tests.length - failures} réussis, ${failures} échoués`);
if (failures) throw new Error(`${failures} test(s) P3.6 en échec`);
