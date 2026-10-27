import 'zone.js/node';
import '@angular/compiler';
import { JSDOM } from 'jsdom';
import { HttpBackend, HttpClient, HttpErrorResponse, HttpEvent, HttpRequest, HttpResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { BrowserDynamicTestingModule, platformBrowserDynamicTesting } from '@angular/platform-browser-dynamic/testing';
import { BehaviorSubject, Observable, Subscriber, of, throwError } from 'rxjs';
import { ProjectRobotCatalog, RobotCatalogEligibility } from '../../core/models/robot-catalog.models';
import { TestProject } from '../../core/models/project.models';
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
  applicationType: 'ANGULAR_SPRING', active: true, robotConfigured: true, configurationVersion: 7 };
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
async function harness(design: Partial<RobotCatalogEligibility> | 'network' = {}) {
  const backend = new PendingBackend(design);
  const api = new ProjectRobotCatalogService(new HttpClient(backend), { getAdminToken: () => '' } as never);
  const context = { projects$: new BehaviorSubject([project, otherProject]), project$: new BehaviorSubject<TestProject | undefined>(project),
    selectProject: (value: TestProject | undefined) => context.project$.next(value) };
  TestBed.configureTestingModule({ imports: [RobotCatalogComponent], providers: [
    { provide: ProjectRobotCatalogService, useValue: api }, { provide: ProjectContextService, useValue: context }
  ] });
  const fixture = TestBed.createComponent(RobotCatalogComponent);
  fixture.detectChanges(); await settle(fixture);
  return { backend, context, fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement };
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

let failures = 0;
for (const { name, run } of tests) {
  try { await run(); console.log(`PASS ${name}`); }
  catch (error) { failures++; console.error(`FAIL ${name}`, error); }
  finally { TestBed.resetTestingModule(); }
}
dom.window.close();
console.log(`Catalogue V4 : ${tests.length} exécutés, ${tests.length - failures} réussis, ${failures} échoués`);
if (failures) throw new Error(`${failures} test(s) en échec`);
