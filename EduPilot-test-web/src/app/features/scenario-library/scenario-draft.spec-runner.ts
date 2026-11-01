import 'zone.js/node';
import '@angular/compiler';
import { securityContextFixtureProvider } from '../../core/testing/security-context.fixture';
import { JSDOM } from 'jsdom';
import { HttpBackend, HttpClient, HttpErrorResponse, HttpEvent, HttpRequest, HttpResponse } from '@angular/common/http';
import { Type, Component, EventEmitter, Output, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ScenarioWorkbenchSession } from '../scenario-workbench/scenario-workbench.state';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { BrowserDynamicTestingModule, platformBrowserDynamicTesting } from '@angular/platform-browser-dynamic/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject, Observable, Subscriber, firstValueFrom, of } from 'rxjs';
import { TestProject } from '../../core/models/project.models';
import { PersistedRobotScenario, PersistedRobotScenarioVersion } from '../../core/models/persisted-robot-scenario.models';
import { CoherentRobotPlanPreviewReceipt, RobotPlanPreviewAnalysis } from '../../core/models/robot-scenario-workflow.models';
import { AssembledRobotPlan } from '../../core/models/robot-specification.models';
import { ProjectContextService } from '../../core/services/project-context.service';
import { TestProjectService } from '../../core/services/test-project.service';
import { ProjectRobotCatalogService } from '../../core/services/project-robot-catalog.service';
import { PersistedRobotScenarioService } from '../../core/services/persisted-robot-scenario.service';
import { RobotPlanPreviewApiService } from '../../core/services/robot-plan-preview-api.service';
import { RobotScenarioWorkflowApiService } from '../../core/services/robot-scenario-workflow-api.service';
import { VersionedRobotExecutionApiService } from '../../core/services/versioned-robot-execution-api.service';
import { DraftCreationSession } from '../scenario-workbench/draft-creation.state';
import { ScenarioWorkbenchComponent } from '../scenario-workbench/scenario-workbench.component';
import { PreviewDraftComponent } from '../scenario-workbench/preview-draft.component';
import { ScenarioVersionComponent } from './scenario-version.component';
import { ScenarioLibraryComponent } from './scenario-library.component';
import { routes } from '../../app.routes';

const dom = new JSDOM('<!doctype html><html><head><base href="/"></head><body></body></html>', { url: 'http://edupilot.test/' });
for (const name of ['window','document','navigator','Node','Element','HTMLElement','HTMLInputElement','HTMLTextAreaElement','Event','KeyboardEvent','MouseEvent','Document','getComputedStyle'] as const)
  Object.defineProperty(globalThis, name, { configurable: true, value: dom.window[name] });
TestBed.initTestEnvironment(BrowserDynamicTestingModule, platformBrowserDynamicTesting());
const tests: { name: string; run: () => void | Promise<void> }[] = [];
function test(name: string, run: () => void | Promise<void>): void { tests.push({ name, run }); }
function assert(value: unknown, message: string): asserts value { if (!value) throw new Error(message); }
function equal(actual: unknown, expected: unknown, message: string): void { assert(Object.is(actual, expected), `${message}: ${String(actual)} != ${String(expected)}`); }
async function tick(fixture?: { detectChanges(): void }): Promise<void> { await new Promise<void>(r => setTimeout(r, 0)); fixture?.detectChanges(); }

const project: TestProject = { id: 'p', name: 'Projet A', technicalKey: 'a', active: true, configurationVersion: 1, robotConfigured: true, projectRevision: 1, applicationType: 'ANGULAR_SPRING', description: null };
const otherProject = { ...project, id: 'other', name: 'Projet B' };
const assembly: AssembledRobotPlan = { status: 'ASSEMBLED', projectId: 'p', catalogConfigurationVersion: 1, registryVersion: 'registry', mappingRulesetVersion: 'rules',
  plan: { schemaVersion: '1.0', name: 'Élèves', steps: [{ keyword: 'Ouvrir', arguments: ['/eleves'] }] },
  traces: [{ businessStepIndex: 0, robotStepIndex: 0, capabilityType: 'NAVIGATION', keywordName: 'Ouvrir', ruleId: 'rule', assertionReferences: [] }], diagnostics: [] };
const analysis: RobotPlanPreviewAnalysis = { understanding: { intent: 'Élèves', preconditions: [], steps: [{ action: 'Ouvrir les élèves', data: [], assertion: 'La page apparaît' }], testData: [], assertions: ['La page apparaît'], ambiguities: [], clarificationQuestions: [], assumptions: [], missingInformation: [] },
  understandingStatus: 'COMPLETE', mappingStatus: 'MAPPED', mappingDiagnosticStatus: 'MAPPED', generationAllowed: true, issues: [], clarificationQuestions: [], mappingRuleIds: ['rule'],
  mappingDiagnostics: [{ stepIndex: 0, status: 'MAPPED', capability: { stepIndex: 0, type: 'NAVIGATION', target: 'élèves', arguments: ['/eleves'] },
    keywordName: 'Ouvrir', ruleId: 'rule', message: null }] };
function preview(): CoherentRobotPlanPreviewReceipt { return { previewId: 'preview', expiresAt: new Date(Date.now() + 60_000).toISOString(), analysis, robotPlanAssembly: assembly }; }
const scenario: PersistedRobotScenario = { id: 's', projectId: 'p', businessName: 'Scénario enregistré', status: 'ACTIVE', createdAt: '2026-10-23T10:00:00Z', updatedAt: '2026-10-23T10:00:00Z' };
const version: PersistedRobotScenarioVersion = { id: 'v', scenarioId: 's', projectId: 'p', versionNumber: 1, catalogConfigurationVersion: 1, businessDescription: 'Description persistée', robotPlanJson: JSON.stringify(assembly.plan),
  robotSource: null, robotSourceSha256: null, publicationStatus: 'DRAFT', publishedSuiteReference: null, publishedAt: null, createdAt: '2026-10-23T10:00:00Z' };
const deterministic = { projectId: 'p', scenarioId: 's', versionId: 'v', kind: 'DETERMINISTIC', robotPlanAssembly: assembly };
const historical = { ...deterministic, kind: 'HISTORICAL', robotPlanAssembly: null };
const draftReceipt = { scenarioId: 's', versionId: 'v', versionNumber: 1, publicationStatus: 'DRAFT' };
const allRequests: HttpRequest<unknown>[] = [];
class Backend implements HttpBackend {
  pending: { request: HttpRequest<unknown>; observer: Subscriber<HttpEvent<unknown>>; cancelled: boolean }[] = [];
  handle(request: HttpRequest<unknown>): Observable<HttpEvent<unknown>> {
    return new Observable(observer => {
      allRequests.push(request);
      // D5 archive reads have their own controlled contract suite; these fixtures have no audits or V11 operation.
      const match = request.url.match(/test-projects\/([^/]+)\/scenarios\/([^/]+)\/versions\/([^/]+)\/(preparation-audits|publication-operation)$/);
      if (match && request.method === 'GET') {
        if (match[4] === 'preparation-audits') {
          observer.next(new HttpResponse({status:200,body:{projectId:decodeURIComponent(match[1]),scenarioId:decodeURIComponent(match[2]),versionId:decodeURIComponent(match[3]),businessValidations:[],sourcePreparation:null}})); observer.complete();
        } else observer.error(new HttpErrorResponse({status:404,error:{code:'PUBLICATION_OPERATION_NOT_FOUND',message:'No operation'}}));
        return;
      }
      const p = { request, observer, cancelled: false }; this.pending.push(p); return () => { p.cancelled = true; };
    });
  }
  index(suffix: string): number {
    const i = this.pending.findIndex(p => !p.observer.closed && p.request.url.endsWith(suffix)); assert(i >= 0, `requête absente ${suffix}`); return i;
  }
  respond(body: unknown, index = this.pending.length - 1): void { this.pending[index].observer.next(new HttpResponse({ status: 200, body })); this.pending[index].observer.complete(); }
  fail(status: number, code: string, index = this.pending.length - 1): void { this.pending[index].observer.error(new HttpErrorResponse({ status, error: { code, message: code } })); }
}
async function mount<T>(component: Type<T>) {
  const backend = new Backend(), http = new HttpClient(backend);
  const context = { project$: new BehaviorSubject<TestProject | undefined>(project), projects$: new BehaviorSubject<TestProject[]>([project]), environment$: new BehaviorSubject(undefined) };
  const params = new BehaviorSubject(convertToParamMap({ scenarioId: 's', versionId: 'v' }));
  const query = new BehaviorSubject(convertToParamMap({ projectId: 'p' }));
  const projects = { getAdminToken: () => 'local-test', listEnvironments: () => of([]) } as unknown as TestProjectService;
  TestBed.configureTestingModule({ imports: [component], providers: [provideRouter([]),
    { provide: ActivatedRoute, useValue: { paramMap: params, queryParamMap: query, snapshot: { url: [], params: {}, queryParams: {} } } },
    { provide: ProjectContextService, useValue: context }, { provide: TestProjectService, useValue: projects },
    { provide: RobotPlanPreviewApiService, useValue: new RobotPlanPreviewApiService(http) },
    { provide: RobotScenarioWorkflowApiService, useValue: new RobotScenarioWorkflowApiService(http) },
    { provide: VersionedRobotExecutionApiService, useValue: { listForScenario: () => of([]), start: () => of({}) } },
    { provide: PersistedRobotScenarioService, useValue: new PersistedRobotScenarioService(http) },
    { provide: ProjectRobotCatalogService, useValue: new ProjectRobotCatalogService(http, projects) }
  ] });
  const fixture = TestBed.createComponent(component); fixture.detectChanges(); await tick(fixture);
  return { backend, fixture, context, params, query, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement,
    text: () => (fixture.nativeElement as HTMLElement).textContent ?? '' };
}
// Keep the legacy explicit-save component/API regression suite independent of the new AI screen.
@Component({standalone:true,imports:[CommonModule,PreviewDraftComponent],template:`
  <details *ngIf="preview as receipt" open><summary>DRAFT historique</summary>
    <app-preview-draft [projectId]="session.project!.id" [preview]="receipt" [expired]="session.state.kind === 'expired'" (draftCreated)="draftCreated.emit($event)" />
  </details>`})
class LegacyPreviewHostComponent {
  readonly session=new ScenarioWorkbenchSession(inject(RobotPlanPreviewApiService));
  @Output() draftCreated=new EventEmitter<unknown>();
  private readonly subscription=inject(ProjectContextService).project$.subscribe(p=>this.session.setProject(p));
  get preview(){const state=this.session.state;return state.kind==='assembled'||state.kind==='expired'?state.preview:undefined;}
  generate(){this.session.generate();}
  ngOnDestroy(){this.subscription.unsubscribe();this.session.dispose();}
}
async function workbench() {
  const h = await mount(LegacyPreviewHostComponent);
  h.component.session.setText('Description métier pour les élèves'); h.component.generate(); h.fixture.detectChanges();
  h.backend.respond(preview()); await tick(h.fixture);
  const child = h.fixture.debugElement.query(By.directive(PreviewDraftComponent)).componentInstance as PreviewDraftComponent;
  assert(child.session, 'session de création');
  child.session.name = '  Nom métier  '; child.session.description = '  Description métier  '; h.fixture.detectChanges(); await tick(h.fixture);
  return { ...h, child, draft: child.session };
}
function respondVersion(h: { backend: Backend }, provenance: unknown = deterministic, v = version): void {
  h.backend.respond(scenario, h.backend.index('/scenarios/s'));
  h.backend.respond(v, h.backend.index('/versions/v'));
  h.backend.respond(provenance, h.backend.index('/versions/v/provenance'));
}
async function library() {
  const h = await mount(ScenarioLibraryComponent);
  h.backend.respond([scenario], h.backend.index('/scenarios'));
  h.component.select(scenario); h.backend.respond([version]); await tick(h.fixture);
  return h;
}

test('composant historique : création explicite, payload exact, aucun POST DRAFT après preview seule', async () => {
  const h = await workbench(); equal(h.backend.pending.length, 1, 'preview seule');
  assert(h.element.querySelector('#draft-name') && h.element.querySelector('#draft-description'), 'métadonnées demandées');
  const input = h.element.querySelector('#draft-name') as HTMLInputElement;
  equal(input.maxLength, 160, 'limite nom'); equal((h.element.querySelector('#draft-description') as HTMLTextAreaElement).maxLength, 4000, 'limite description');
  h.child.submit(); h.fixture.detectChanges();
  const request = h.backend.pending[1].request;
  equal(request.method, 'POST', 'POST'); equal(request.url, '/api/test-projects/p/scenarios/from-preview', 'endpoint D1');
  equal(request.serializeBody(), JSON.stringify({ previewId: 'preview', businessName: 'Nom métier', businessDescription: 'Description métier' }), 'payload canonique');
  equal(request.headers.get('X-EduPilot-Admin-Token'), null, 'aucun jeton navigateur');
});
test('double clic DRAFT et métadonnées figées pendant la requête', async () => {
  const h = await workbench(); h.child.submit(); h.child.submit(); h.child.submit(); h.fixture.detectChanges(); await tick(h.fixture);
  equal(h.backend.pending.length, 2, 'un POST de création'); equal(h.draft.state.kind, 'pending', 'en cours');
  assert((h.element.querySelector('#draft-name') as HTMLInputElement).disabled, 'nom figé');
  assert((h.element.querySelector('#draft-description') as HTMLTextAreaElement).disabled, 'description figée');
});
for (const [name, description, allowed] of [['', 'Description', false], ['   ', 'Description', false], ['Nom', '', false],
  ['a'.repeat(160), 'd'.repeat(4000), true], ['a'.repeat(161), 'Description', false], ['Nom', 'd'.repeat(4001), false]] as const) {
  test(`validation métadonnées ${name.length}/${description.length} autorisée=${allowed}`, () => {
    const d = new DraftCreationSession({ createDraft: () => { throw new Error('interdit'); } }, 'p', preview()); d.name = name; d.description = description;
    equal(d.canCreate, allowed, 'validation'); d.dispose();
  });
}
test('succès uniquement sur reçu serveur et lien adressable vers la version', async () => {
  const h = await workbench(); h.child.submit(); h.fixture.detectChanges();
  let emittedReceipt: unknown;
  let emittedCount = 0;
  h.component.draftCreated.subscribe(receipt => { emittedReceipt = receipt; emittedCount++; });
  assert(!h.text().includes('Reçu serveur obtenu'), 'pas de succès optimiste');
  h.backend.respond(draftReceipt); await tick(h.fixture);
  equal(emittedReceipt, draftReceipt, 'reçu DRAFT transmis une seule fois au workflow parent');
  equal(emittedCount, 1, 'un seul événement après le reçu serveur');
  assert(h.text().includes('Reçu serveur obtenu'), 'reçu confirmé');
  equal(h.element.querySelector('.version-link')?.getAttribute('href'), '/scenario-library/s/versions/v?projectId=p', 'lien exact');
  equal(h.backend.pending.length, 2, 'aucune lecture ou mutation implicite après le reçu'); h.child.submit(); equal(h.backend.pending.length, 2, 'pas de recréation après succès');
});
test('replier la section DRAFT conserve la session et les champs saisis', async () => {
  const h = await workbench();
  const section = h.element.querySelector('app-preview-draft')?.closest('details') as HTMLDetailsElement | null;
  assert(section?.open, 'section DRAFT ouverte après la preview');
  h.draft.name = 'Nom conservé'; h.draft.description = 'Description conservée'; h.fixture.detectChanges();
  section.open = false; section.dispatchEvent(new dom.window.Event('toggle')); h.fixture.detectChanges(); await tick(h.fixture);
  equal(section.open, false, 'section repliée');
  equal(h.child.session, h.draft, 'session non recréée');
  equal((h.element.querySelector('#draft-name') as HTMLInputElement).value, 'Nom conservé', 'nom conservé');
  equal((h.element.querySelector('#draft-description') as HTMLTextAreaElement).value, 'Description conservée', 'description conservée');
  equal(h.backend.pending.length, 1, 'aucune analyse ou création déclenchée par le repli');
});
for (const status of [0, 502, 503, 504]) {
  test(`résultat ambigu HTTP ${status} : aucun retry automatique ni succès`, async () => {
    const h = await workbench(); h.child.submit(); h.backend.fail(status, 'SERVICE_UNAVAILABLE'); await tick(h.fixture);
    equal(h.draft.state.kind, 'ambiguous', 'résultat inconnu'); equal(h.backend.pending.length, 2, 'pas de retry');
    assert(h.text().includes('Résultat inconnu'), 'ambiguïté visible'); assert(!h.text().includes('Reçu serveur obtenu'), 'aucun succès');
  });
}
test('répétition idempotente explicite : même payload malgré changement des champs et expiration', async () => {
  const h = await workbench(); h.child.submit(); const original = h.backend.pending[1].request.serializeBody();
  h.backend.fail(504, 'TIMEOUT'); await tick(h.fixture);
  h.draft.name = 'Différent'; h.draft.description = 'Différente';
  const state=h.component.session.state; assert(state.kind==='assembled','preview assemblée');
  state.preview.expiresAt=new Date(Date.now()-1).toISOString(); h.component.session.refreshExpiration(); h.fixture.detectChanges();
  equal(h.child.session,h.draft,'session canonique conservée après expiration');
  h.child.submit(); equal(h.backend.pending[2].request.serializeBody(), original, 'requête figée exacte');
  h.backend.respond(draftReceipt); await tick(h.fixture); equal(h.draft.state.kind, 'success', 'répétition confirmée');
});
for (const [status, code] of [[409,'PREVIEW_ALREADY_CONSUMED'],[410,'PREVIEW_EXPIRED'],[403,'PREVIEW_ACTOR_MISMATCH'],[403,'PROJECT_PERMISSION_DENIED'],[401,'ADMIN_TOKEN_INVALID']] as const) {
  test(`refus ${code} conservé sans création supposée`, async () => {
    const h = await workbench(); h.child.submit(); h.backend.fail(status,code); await tick(h.fixture);
    equal(h.draft.state.kind, 'error', 'refus explicite'); assert(h.text().includes(code), 'code');
    if (status === 409 || status === 410) assert(!h.draft.canRepeat, 'pas de répétition impossible');
    assert(!h.text().includes('Reçu serveur obtenu'), 'pas de succès'); equal(h.backend.pending.length, 2, 'pas de retry');
  });
}
test('réponse 200 mal formée ne confirme pas la création', async () => {
  const h = await workbench(); h.child.submit(); h.backend.respond({}); await tick(h.fixture);
  equal(h.draft.state.kind, 'ambiguous', 'réponse sans reçu'); assert(!h.text().includes('Reçu serveur obtenu'), 'pas de succès');
});
test('preview expirée côté interface : aucune action de première création', async () => {
  const h = await workbench(); h.draft.locallyExpired = true; h.fixture.detectChanges(); h.child.submit();
  equal(h.backend.pending.length, 1, 'aucun POST DRAFT');
  assert(![...h.element.querySelectorAll('button')].some(b => b.textContent === 'Créer le brouillon'), 'action absente');
});
test('changement de texte ou projet annule la création affichée et ignore son reçu tardif', async () => {
  const h = await workbench(); h.child.submit(); const old = h.backend.pending.length - 1;
  h.component.session.setText('Nouveau contenu métier'); h.fixture.detectChanges(); assert(h.backend.pending[old].cancelled, 'abonnement arrêté');
  h.context.project$.next(otherProject); h.fixture.detectChanges(); h.backend.respond(draftReceipt, old); await tick(h.fixture);
  assert(!h.text().includes('Reçu serveur obtenu'), 'ancien reçu ignoré'); equal(h.element.querySelector('app-preview-draft'), null, 'session supprimée');
});
test('soumission native du formulaire DRAFT appelle uniquement la création demandée', async () => {
  const h=await workbench(); const button=h.element.querySelector('app-preview-draft button') as HTMLButtonElement;
  assert(!button.disabled,'action explicite disponible'); button.click(); h.fixture.detectChanges();
  equal(h.backend.pending.length,2,'un appel preview puis un appel DRAFT');
  equal(h.backend.pending[1].request.url,'/api/test-projects/p/scenarios/from-preview','bonne action');
});
for(const status of [201,409]) {
  test(`preview non admissible HTTP ${status} ne propose aucune création DRAFT`,async()=>{
    const h=await mount(ScenarioWorkbenchComponent); h.component.session.setText('Description métier pour les élèves'); h.component.generate(); h.fixture.detectChanges();
    if(status===201)h.backend.respond({...preview(),analysis:undefined});
    else {
      const i=h.backend.pending.length-1;
      h.backend.pending[i].observer.error(new HttpErrorResponse({status:409,error:{code:'PREVIEW_NOT_ASSEMBLED',message:'Refus',
        analysis:{...analysis,generationAllowed:false,understandingStatus:'INCOMPLETE'},
        robotPlanAssembly:{...assembly,status:'NOT_ASSEMBLED',plan:null,traces:[],diagnostics:[]}}}));
    }
    await tick(h.fixture); equal(h.element.querySelector('app-preview-draft'),null,'aucun formulaire DRAFT'); equal(h.backend.pending.length,status===409?2:1,'DRAFT automatique seulement si compréhension structurée exploitable');
  });
}
test('rechargement après réponse perdue ne restaure ni succès supposé ni mutation', async()=>{
  const first=await workbench(); first.child.submit(); first.backend.fail(0,'NETWORK'); await tick(first.fixture);
  equal(first.draft.state.kind,'ambiguous','résultat inconnu'); first.fixture.destroy(); TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] });
  const second=await mount(ScenarioWorkbenchComponent); equal(second.backend.pending.length,0,'aucun POST automatique');
  assert(!second.text().includes('Reçu serveur obtenu'),'aucun succès inventé');
});
test('route de version et lecture froide sans preview ni données en mémoire', async () => {
  equal(routes.find(r => r.path === 'scenario-library/:scenarioId/versions/:versionId')?.component, ScenarioVersionComponent, 'route');
  const h = await mount(ScenarioVersionComponent); equal(h.backend.pending.length, 3, 'trois GET de consultation');
  respondVersion(h); await tick(h.fixture);
  for (const text of ['Scénario enregistré','DRAFT','Description persistée','Déterministe','Catalogue enregistré : V1','Ouvrir','Étape métier 1 → étape Robot 1','registry','rules']) assert(h.text().includes(text), `rendu ${text}`);
  // D4 adds an explicit GET action; opening a version still performs no mutation.
  assert(h.backend.pending.every(p => p.request.method === 'GET'), 'consultation sans mutation');
  equal(h.element.querySelectorAll('.validate-business,.prepare-source,input,textarea').length, 0, 'aucune mutation ni édition avant revue');
  assert(!h.text().includes('Source Robot enregistrée'), 'source nulle absente');
  assert(!h.text().includes('Validé métier') && !h.text().includes('Source préparée'), 'pas de statut extrapolé');
});
test('rechargement de page relit durablement la même version', async () => {
  const first = await mount(ScenarioVersionComponent); respondVersion(first); await tick(first.fixture); first.fixture.destroy(); TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] });
  const second = await mount(ScenarioVersionComponent); equal(second.backend.pending.length, 3, 'nouvelles lectures');
  respondVersion(second); await tick(second.fixture); assert(second.text().includes('Description persistée'), 'contenu restauré par GET');
});
test('version historique publiée : source affichée et absence de traces inventées', async () => {
  const h = await mount(ScenarioVersionComponent); respondVersion(h, historical, { ...version, publicationStatus: 'PUBLISHED', robotSource: '*** Test Cases ***\nHistorique' }); await tick(h.fixture);
  assert(h.text().includes('Historique') && h.text().includes('PUBLISHED') && h.text().includes('Source Robot enregistrée'), 'historique');
  equal(h.element.querySelector('.traces'), null, 'aucune trace inventée'); equal(h.element.querySelector('form'), null, 'lecture seule');
});
for (const [status, code] of [[404,'SCENARIO_VERSION_NOT_FOUND'],[403,'PROJECT_PERMISSION_DENIED'],[409,'SCENARIO_PROVENANCE_INTEGRITY_INVALID'],[0,'REQUEST_FAILED']] as const) {
  test(`consultation refuse ${code} sans ancien résultat`, async () => {
    const h = await mount(ScenarioVersionComponent); h.backend.fail(status,code,h.backend.index('/provenance')); await tick(h.fixture);
    assert(h.element.querySelector('[role="alert"]'), 'erreur visible'); assert(h.text().includes(code), 'code'); equal(h.component.view.kind, 'error', 'pas de rendu fiable');
  });
}
test('changement de projet et retours hors ordre : vue précédente effacée', async () => {
  const h = await mount(ScenarioVersionComponent); respondVersion(h); await tick(h.fixture);
  h.context.project$.next(otherProject); h.fixture.detectChanges(); equal(h.component.view.kind, 'waiting', 'projet du lien différent');
  assert(!h.text().includes('Description persistée'), 'ancienne description supprimée'); equal(h.backend.pending.length, 3, 'pas de GET hors projet du lien');
  h.query.next(convertToParamMap({})); h.fixture.detectChanges(); equal(h.backend.pending.length, 6, 'nouveau contexte');
  h.context.project$.next(project); h.fixture.detectChanges();
  h.backend.respond({ ...scenario, projectId: 'other' },3); h.backend.respond({ ...version, projectId: 'other' },4); h.backend.respond({ ...historical, projectId:'other' },5); await tick(h.fixture);
  equal(h.component.view.kind, 'loading', 'anciens GET ignorés'); respondVersion(h); await tick(h.fixture); equal(h.component.view.kind, 'ready', 'contexte courant');
});
for (const bad of [null, { ...historical, kind:'UNKNOWN' }, { ...historical, projectId:'other' }, { ...historical, robotPlanAssembly:assembly }, { ...deterministic, robotPlanAssembly:null }]) {
  test(`provenance mal formée ${String(bad?.kind)} : pas de classification historique par défaut`, async () => {
    const h = await mount(ScenarioVersionComponent); respondVersion(h,bad); await tick(h.fixture);
    equal(h.component.view.kind,'error','contrat refusé'); assert(h.text().includes('PROVENANCE_CONTRACT_INVALID'),'code');
  });
}
test('GETs de version et preuve incohérents sont refusés', async () => {
  const h = await mount(ScenarioVersionComponent); respondVersion(h,deterministic,{ ...version, catalogConfigurationVersion:99 }); await tick(h.fixture);
  equal(h.component.view.kind,'error','incohérence'); assert(h.text().includes('VERSION_READ_INCONSISTENT'),'code');
});
test('bibliothèque : liens adressables vers toutes les versions', async () => {
  const h = await library(); equal(h.element.querySelector('a')?.getAttribute('href'),'/scenario-library/s/versions/v?projectId=p','lien projet-scopé');
});
for (const kind of ['DETERMINISTIC','HISTORICAL','unknown','error','integrity'] as const) {
  test(`éditeur historique ${kind} : autorisé uniquement pour HISTORICAL PUBLISHED`, async () => {
    const h = await library(); const published = { ...version, publicationStatus:'PUBLISHED' as const };
    h.component.selectVersion(published); h.backend.respond(published,h.backend.index('/versions/v')); await tick(h.fixture);
    h.component.startDraft(); equal(h.component.draft,undefined,'inconnu bloqué avant réception');
    if(kind==='error'||kind==='integrity') h.backend.fail(kind==='integrity'?409:503,kind==='integrity'?'SCENARIO_PROVENANCE_INTEGRITY_INVALID':'SERVICE_UNAVAILABLE',h.backend.index('/provenance'));
    else if(kind!=='unknown') h.backend.respond(kind==='HISTORICAL'?historical:deterministic,h.backend.index('/provenance'));
    await tick(h.fixture); equal(h.component.canEditHistorical,kind==='HISTORICAL','garde'); h.component.startDraft(); h.fixture.detectChanges();
    equal(!!h.component.draft,kind==='HISTORICAL','éditeur');
    assert(h.backend.pending.every(p=>p.request.method==='GET'),'aucun POST historique');
  });
}
test('HISTORICAL DRAFT garde la règle historique PUBLISHED et ne permet aucune mutation', async () => {
  const h = await library(); h.component.selectVersion(version); h.backend.respond(version,h.backend.index('/versions/v')); h.backend.respond(historical,h.backend.index('/provenance')); await tick(h.fixture);
  assert(!h.component.canEditHistorical,'DRAFT bloqué'); h.component.startDraft(); equal(h.component.draft,undefined,'aucun éditeur');
});
test('bibliothèque : nouvelle sélection invalide immédiatement la classification historique', async () => {
  const h = await library(); const pub={...version,publicationStatus:'PUBLISHED' as const};
  h.component.selectVersion(pub); h.backend.respond(pub,h.backend.index('/versions/v')); h.backend.respond(historical,h.backend.index('/provenance')); await tick(h.fixture);
  h.component.startDraft(); assert(h.component.draft,'local historique');
  h.component.selectVersion({...pub,id:'v2'}); h.fixture.detectChanges(); assert(!h.component.canEditHistorical && !h.component.draft,'ancien droit supprimé');
  h.context.project$.next(otherProject); h.fixture.detectChanges(); equal(h.component.selectedVersion,undefined,'ancienne version effacée');
});
test('bibliothèque : provenance historique tardive ne remplace pas la nouvelle classification',async()=>{
  const h=await library(); const pub={...version,publicationStatus:'PUBLISHED' as const}; h.component.selectVersion(pub);
  const oldVersion=h.backend.index('/versions/v'),oldProof=h.backend.index('/provenance');
  const second={...pub,id:'v2'}; h.component.selectVersion(second);
  h.backend.respond(second,h.backend.index('/versions/v2')); h.backend.respond({...deterministic,versionId:'v2'},h.backend.index('/versions/v2/provenance')); await tick(h.fixture);
  h.backend.respond(pub,oldVersion); h.backend.respond(historical,oldProof); await tick(h.fixture);
  equal(h.component.selectedVersion?.id,'v2','version courante'); equal(h.component.provenance?.kind,'DETERMINISTIC','preuve courante'); assert(!h.component.canEditHistorical,'éditeur bloqué');
});
test('bibliothèque : anciennes listes de projet annulées et ignorées',async()=>{
  const h=await mount(ScenarioLibraryComponent); const old=h.backend.index('/scenarios');
  h.context.project$.next(otherProject); h.fixture.detectChanges(); const current=h.backend.index('/other/scenarios');
  h.backend.respond([scenario],old); h.backend.respond([],current); await tick(h.fixture);
  equal(h.component.scenarios.length,0,'aucun scénario du projet précédent'); equal(h.component.project?.id,'other','projet courant');
});
test('contrat GET provenance : URL encodée, sans corps et sans jeton administrateur', async () => {
  const backend=new Backend(), api=new RobotScenarioWorkflowApiService(new HttpClient(backend));
  const result=firstValueFrom(api.getProvenance('p /?','s /?','v /?'));
  const request=backend.pending[0].request;
  equal(request.method,'GET','GET'); equal(request.url,'/api/test-projects/p%20%2F%3F/scenarios/s%20%2F%3F/versions/v%20%2F%3F/provenance','URL');
  equal(request.serializeBody(),null,'aucun corps'); equal(request.headers.keys().length,0,'aucun jeton GET');
  backend.respond({projectId:'p /?',scenarioId:'s /?',versionId:'v /?',kind:'HISTORICAL',robotPlanAssembly:null});
  equal((await result).kind,'HISTORICAL','réponse typée');
});
test('audit des requêtes : sauvegardes DRAFT autorisées, aucune publication, validation, source ou Runner', () => {
  for (const request of allRequests) {
    assert(request.url.startsWith('/api/test-projects/'),'origine AI uniquement');
    if(request.method!=='GET') assert(request.method==='POST' && (request.url.endsWith('/test-specifications/previews')||request.url.endsWith('/scenarios/from-preview')||request.url.endsWith('/scenario-finalization-drafts')),`mutation interdite ${request.url}`);
    assert(!request.url.includes('/analyze')&&!request.url.includes('/business-validation')&&!request.url.includes('/robot-source')&&!request.url.includes('/publish')&&!request.url.includes('/executions'),'pas de D4–D7');
  }
  equal(dom.window.localStorage.length,0,'aucun stockage preview'); equal(dom.window.sessionStorage.length,0,'aucun stockage durable');
});

let failures=0;
for(const {name,run} of tests){try{TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] }); await run();console.log(`PASS ${name}`);}catch(error){failures++;console.error(`FAIL ${name}`,error);}finally{TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] });}}
dom.window.close(); console.log(`D3 : ${tests.length} exécutés, ${tests.length-failures} réussis, ${failures} échoués, 0 ignoré`);
if(failures)throw new Error(`${failures} test(s) D3 en échec`);
