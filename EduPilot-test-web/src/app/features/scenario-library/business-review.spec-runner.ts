import 'zone.js/node';
import '@angular/compiler';
import { securityContextFixtureProvider } from '../../core/testing/security-context.fixture';
import { JSDOM } from 'jsdom';
import { HttpBackend, HttpClient, HttpErrorResponse, HttpEvent, HttpRequest, HttpResponse } from '@angular/common/http';
import { Type } from '@angular/core';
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
import { ScenarioVersionComponent } from './scenario-version.component';
import { BusinessReviewComponent } from './business-review.component';
import { BusinessReviewSession } from './business-review.state';
import { ScenarioBusinessReview, BusinessValidationReceipt, SourcePreparationReceipt } from '../../core/models/robot-scenario-workflow.models';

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
  understandingStatus: 'COMPLETE', mappingStatus: 'MAPPED', mappingDiagnosticStatus: 'MAPPED', generationAllowed: true, issues: [], clarificationQuestions: [], mappingRuleIds: [], mappingDiagnostics: [] };
const scenario: PersistedRobotScenario = { id: 's', projectId: 'p', businessName: 'Scénario enregistré', status: 'ACTIVE', createdAt: '2026-10-23T10:00:00Z', updatedAt: '2026-10-23T10:00:00Z' };
const version: PersistedRobotScenarioVersion = { id: 'v', scenarioId: 's', projectId: 'p', versionNumber: 1, catalogConfigurationVersion: 1, businessDescription: 'Description persistée', robotPlanJson: JSON.stringify(assembly.plan),
  robotSource: null, robotSourceSha256: null, publicationStatus: 'DRAFT', publishedSuiteReference: null, publishedAt: null, createdAt: '2026-10-23T10:00:00Z' };
const deterministic = { projectId: 'p', scenarioId: 's', versionId: 'v', kind: 'DETERMINISTIC', robotPlanAssembly: assembly };
const historical = { ...deterministic, kind: 'HISTORICAL', robotPlanAssembly: null };
const draftReceipt = { scenarioId: 's', versionId: 'v', versionNumber: 1, publicationStatus: 'DRAFT' };
const allRequests: HttpRequest<unknown>[] = [];
class Backend implements HttpBackend {
  pending: { request: HttpRequest<unknown>; observer: Subscriber<HttpEvent<unknown>>; cancelled: boolean }[] = [];
  auditsBody?: unknown;
  holdAudits = false;
  handle(request: HttpRequest<unknown>): Observable<HttpEvent<unknown>> {
    return new Observable(observer => {
      allRequests.push(request);
      // D5 archive reads have their own controlled contract suite; these fixtures have no audits or V11 operation.
      const match = request.url.match(/test-projects\/([^/]+)\/scenarios\/([^/]+)\/versions\/([^/]+)\/(preparation-audits|publication-operation)$/);
      if (match && request.method === 'GET' && !(match[4] === 'preparation-audits' && this.holdAudits)) {
        if (match[4] === 'preparation-audits') {
          const body = this.auditsBody === undefined
            ? {projectId:decodeURIComponent(match[1]),scenarioId:decodeURIComponent(match[2]),versionId:decodeURIComponent(match[3]),businessValidations:[],sourcePreparation:null}
            : this.auditsBody;
          observer.next(new HttpResponse({status:200,body})); observer.complete();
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

const hash = 'a'.repeat(64);
function review(): ScenarioBusinessReview {
  return { projectId:'p',scenarioId:'s',versionId:'v',businessName:scenario.businessName,businessDescription:version.businessDescription,
    plan: structuredClone(assembly.plan), contentHash:hash, provenance:{schemaVersion:1,id:'preview',projectId:'p',actor:{id:'actor',origin:'SIMULATED'},
      createdAt:'2026-01-01T00:00:00Z',expiresAt:'2026-01-01T00:10:00Z',businessRequest:'Demande persistée',understanding:{...analysis.understanding,
        preconditions:['Un compte est disponible'],testData:['Donnée serveur'],assertions:['Assertion serveur'],assumptions:['Hypothèse serveur']},
      validation:{status:'COMPLETE',issues:[],clarificationQuestions:[]},assembly:structuredClone(assembly),catalogHash:'b'.repeat(64),certificationHash:'c'.repeat(64)} };
}
function validation(key: string): BusinessValidationReceipt {
  return {id:'approval',projectId:'p',scenarioId:'s',versionId:'v',contentHash:hash,actor:{id:'actor',origin:'SIMULATED'},idempotencyKey:key,requestHash:'d'.repeat(64),validatedAt:'2026-10-23T12:00:00Z'};
}
function preparation(): SourcePreparationReceipt {
  return {projectId:'p',scenarioId:'s',versionId:'v',validationId:'approval',contentHash:hash,actor:{id:'actor',origin:'SIMULATED'},requestHash:'e'.repeat(64),
    sourceSha256:'f'.repeat(64),sourceBytes:42,generatorVersion:'6.3.6-A/1',certificationHash:'c'.repeat(64),preparedAt:'2026-10-23T12:01:00Z'};
}
async function screen(provenance: unknown = deterministic, v = version, s = scenario) {
  const h = await mount(ScenarioVersionComponent);
  h.backend.respond(s,h.backend.index('/scenarios/s')); h.backend.respond(v,h.backend.index('/versions/v'));
  h.backend.respond(provenance,h.backend.index('/provenance')); await tick(h.fixture);
  const child = h.fixture.debugElement.query(By.directive(BusinessReviewComponent))?.componentInstance as BusinessReviewComponent | undefined;
  return {...h,child};
}
async function loaded() {
  const h = await screen(); assert(h.child?.session,'session D4'); const session = h.child.session;
  session.load(); h.backend.respond(review()); await tick(h.fixture); assert(session.review,'revue chargée');
  return {...h, child:h.child,session};
}
async function approved() {
  const h=await loaded(); h.session.confirmed=true; h.child.validate();
  const command=h.backend.pending.at(-1)!.request.body as {idempotencyKey:string};
  h.backend.respond(validation(command.idempotencyKey)); await tick(h.fixture); assert(h.session.validation,'validation reçue'); return h;
}
test('version DRAFT : revue uniquement sur lecture explicite, aucun POST implicite',async()=>{
  const h=await screen(); assert(h.child,'revue disponible'); equal(h.backend.pending.length,3,'seulement les GET D3');
  assert(!h.element.querySelector('.validation-receipt'),'aucun audit inféré');
  const button=[...h.element.querySelectorAll('button')].find(b=>b.textContent==='Charger le contenu à valider'); assert(button,'lecture clavier accessible');
  button.focus(); equal(document.activeElement,button,'focus clavier'); button.click();
  const req=h.backend.pending.at(-1)!.request; equal(req.method,'GET','lecture');
  equal(req.url,'/api/test-projects/p/scenarios/s/versions/v/business-validation/content','URL réelle'); equal(req.body,null,'sans corps'); equal(req.headers.keys().length,0,'pas de jeton global');
});
test('présentation du contenu serveur exact, hash, assertions et preuve expirée consommée',async()=>{
  const h=await loaded(); const text=h.text();
  for(const value of [scenario.businessName,version.businessDescription,'Ouvrir les élèves','La page apparaît','Un compte est disponible','Donnée serveur','Assertion serveur','Hypothèse serveur',hash,'Ouvrir']) assert(text.includes(value),`rendu ${value}`);
  equal(h.session.review!.provenance!.id,'preview','preuve persistée'); assert(text.includes('ne sont pas reconstruits'),'données absentes signalées');
  assert(!h.session.confirmed,'aucune confirmation implicite'); assert(!h.session.canPrepare,'aucune préparation autorisée');
});
test('confirmation explicite, hash et payload exact, clé stable et double clic',async()=>{
  const h=await loaded(); h.child.validate(); equal(h.backend.pending.length,4,'pas de validation avant confirmation');
  const check=h.element.querySelector('input[type=checkbox]') as HTMLInputElement; check.click(); h.fixture.detectChanges(); assert(h.session.confirmed,'confirmation utilisateur');
  h.child.validate(); h.child.validate(); h.child.prepare(); h.fixture.detectChanges();
  equal(h.backend.pending.length,5,'un seul POST, pas de préparation');
  const req=h.backend.pending.at(-1)!.request, body=req.body as {expectedContentHash:string;idempotencyKey:string};
  equal(req.url,'/api/test-projects/p/scenarios/s/versions/v/business-validation','URL'); equal(req.method,'POST','méthode');
  equal(Object.keys(body).sort().join(','),'expectedContentHash,idempotencyKey','champs limités'); equal(body.expectedContentHash,hash,'hash présenté');
  assert(/^[0-9a-f-]{36}$/.test(body.idempotencyKey),'clé aléatoire'); equal(req.headers.get('X-EduPilot-Admin-Token'),null,'aucun jeton navigateur');
  assert(!h.text().includes('Validation métier confirmée'),'pas de succès optimiste');
});
test('reçu confirmé, aucune préparation implicite, source séparée, version DRAFT',async()=>{
  const h=await approved(); equal(h.backend.pending.length,5,'validation seule'); assert(h.text().includes('Validation métier confirmée'),'reçu');
  h.child.prepare(); h.child.prepare(); equal(h.backend.pending.length,6,'préparation unique');
  const req=h.backend.pending.at(-1)!.request;
  equal(req.url,'/api/test-projects/p/scenarios/s/versions/v/robot-source','URL préparation');
  equal(req.serializeBody(),JSON.stringify({validationId:'approval',expectedContentHash:hash}),'payload exact');
  h.backend.respond(preparation()); await tick(h.fixture); equal(h.backend.pending.length,6,'pas de lecture implicite ni publication');
  assert(h.text().includes('Préparation confirmée'),'confirmation'); assert(h.text().includes('ne vaut pas publication'),'séparation');
  h.session.readSource(); const get=h.backend.pending.at(-1)!.request; equal(get.method,'GET','source lue'); equal(get.url,'/api/test-projects/p/scenarios/s/versions/v','GET version existant');
  h.backend.respond({...version,robotSource:'*** Test Cases ***\nSource serveur',robotSourceSha256:preparation().sourceSha256}); await tick(h.fixture);
  assert(h.element.querySelector('.prepared-source')?.textContent?.includes('Source serveur'),'source serveur affichée'); equal(h.session.sourceVersion?.publicationStatus,'DRAFT','reste DRAFT');
});
for(const status of [0,502,503,504]) {
  test(`validation ambiguë HTTP ${status} : pas de succès ni retry, même demande manuelle`,async()=>{
    const h=await loaded(); h.session.confirmed=true; h.child.validate(); const body=h.backend.pending.at(-1)!.request.serializeBody();
    h.backend.fail(status,'TIMEOUT'); await tick(h.fixture); equal(h.session.validationState,'ambiguous','ambiguïté'); equal(h.backend.pending.length,5,'pas de retry');
    assert(!h.session.canPrepare&&!h.session.validation,'pas de validation fabriquée'); h.child.prepare(); equal(h.backend.pending.length,5,'préparation bloquée');
    h.child.repeatValidation(); h.child.repeatValidation(); equal(h.backend.pending.length,6,'un renvoi explicite'); equal(h.backend.pending.at(-1)!.request.serializeBody(),body,'même clé et hash');
    const command=h.backend.pending.at(-1)!.request.body as {idempotencyKey:string}; h.backend.respond(validation(command.idempotencyKey)); await tick(h.fixture);
    equal(h.session.validationState,'confirmed','reçu récupéré sans nouvelle clé');
  });
}
test('préparation ambiguë, même validationId et hash lors de la répétition',async()=>{
  const h=await approved(); h.child.prepare(); const body=h.backend.pending.at(-1)!.request.serializeBody(); h.backend.fail(504,'TIMEOUT'); await tick(h.fixture);
  equal(h.session.preparationState,'ambiguous','inconnu'); assert(!h.session.preparation,'pas de succès'); equal(h.backend.pending.length,6,'aucun retry');
  h.child.repeatPreparation(); h.child.repeatPreparation(); equal(h.backend.pending.length,7,'un renvoi'); equal(h.backend.pending.at(-1)!.request.serializeBody(),body,'demande identique');
  h.backend.respond(preparation()); await tick(h.fixture); equal(h.session.preparationState,'confirmed','reçu récupéré');
});
for(const op of ['validation','preparation'] as const) for(const anomaly of ['missing','project','hash','identifier','audit']) {
  test(`reçu ${op} ${anomaly} incohérent : résultat ambigu, aucune progression`,async()=>{
    const h=op==='validation'?await loaded():await approved();
    if(op==='validation'){h.session.confirmed=true;h.child.validate();}else h.child.prepare();
    const command=h.backend.pending.at(-1)!.request.body as {idempotencyKey:string};
    const value:Record<string,unknown>=op==='validation'?{...validation(command.idempotencyKey)}:{...preparation()};
    if(anomaly==='project')value.projectId='other'; if(anomaly==='hash')value.contentHash='0'.repeat(64);
    if(anomaly==='identifier')value[op==='validation'?'idempotencyKey':'validationId']='wrong'; if(anomaly==='audit')value.requestHash=null;
    h.backend.respond(anomaly==='missing'?null:value); await tick(h.fixture);
    equal(op==='validation'?h.session.validationState:h.session.preparationState,'ambiguous','pas de reçu confirmé');
    assert(op==='validation'?!h.session.validation:!h.session.preparation,'aucun reçu inventé');
  });
}
for(const [status,code,eligibility] of [[403,'PROJECT_PERMISSION_DENIED',undefined],[401,'ADMIN_TOKEN_INVALID',undefined],
  [409,'SCENARIO_REVIEW_STALE',undefined],[409,'BUSINESS_VALIDATION_STALE',undefined],
  [409,'BUSINESS_VALIDATION_IDEMPOTENCY_CONFLICT',undefined],[409,'SOURCE_PREPARATION_IDEMPOTENCY_CONFLICT',undefined],
  [409,'PROJECT_ROBOT_CATALOG_UNAVAILABLE','CERTIFICATION_EXPIRED'],[409,'CURRENT_CERTIFICATION_REQUIRED',undefined]] as const) {
  test(`refus ${code} : pas d’état inventé et nouvelle lecture imposée`,async()=>{
    const h=await approved(); h.child.prepare(); const pending=h.backend.pending.at(-1)!;
    pending.observer.error(new HttpErrorResponse({status,error:{code,message:'Refus serveur',catalogEligibilityStatus:eligibility}})); await tick(h.fixture);
    assert(h.text().includes(code)&&h.text().includes('Refus serveur'),'détails'); if(eligibility)assert(h.text().includes(eligibility),'statut V4 préservé');
    assert(!h.session.validation&&!h.session.preparation&&!h.session.confirmed,'confirmation invalidée');
    const count=h.backend.pending.length; h.child.prepare(); h.child.repeatPreparation(); h.child.validate(); equal(h.backend.pending.length,count,'pas de nouvelle mutation');
    h.session.load(); const newReview=review(); h.backend.respond(newReview); await tick(h.fixture); assert(!h.session.confirmed,'nouvelle confirmation nécessaire');
  });
}
test('nouvelle lecture change le hash et impose une nouvelle clé et confirmation',async()=>{
  const h=await loaded(); h.session.confirmed=true; h.child.validate(); const first=h.backend.pending.at(-1)!.request.body as {idempotencyKey:string};
  h.backend.fail(409,'SCENARIO_REVIEW_STALE'); await tick(h.fixture); h.session.load(); const changed=review(); changed.contentHash='1'.repeat(64);
  h.backend.respond(changed); await tick(h.fixture); assert(!h.session.confirmed,'ancienne confirmation effacée');
  h.child.validate(); equal(h.backend.pending.length,6,'pas de POST sans confirmation'); h.session.confirmed=true; h.child.validate();
  const command=h.backend.pending.at(-1)!.request.body as {idempotencyKey:string;expectedContentHash:string};
  equal(command.expectedContentHash,changed.contentHash,'nouveau hash'); assert(command.idempotencyKey!==first.idempotencyKey,'nouvelle tentative');
});
for(const anomaly of ['null','scope','hash','description','plan','proof','understanding','validation','catalog']) {
  test(`contenu ${anomaly} incohérent : aucune action possible`,async()=>{
    const h=await screen(); assert(h.child?.session,'session'); h.child.session.load(); const r=review();
    if(anomaly==='scope')r.versionId='other'; if(anomaly==='hash')r.contentHash='bad'; if(anomaly==='description')r.businessDescription='Modifiée';
    if(anomaly==='plan')r.plan.steps[0].arguments=['Substitution']; if(anomaly==='proof')r.provenance!.assembly={...assembly,projectId:'other'};
    if(anomaly==='understanding')(r.provenance as unknown as Record<string,unknown>).understanding=null;
    if(anomaly==='validation')r.provenance!.validation.status='INCOMPLETE'; if(anomaly==='catalog')r.provenance!.assembly={...assembly,catalogConfigurationVersion:99};
    h.backend.respond(anomaly==='null'?null:r); await tick(h.fixture); assert(!h.child.session.review,'revue non présentée comme approuvable');
    h.child.session.confirmed=true; h.child.validate(); h.child.prepare(); equal(h.backend.pending.length,4,'aucune mutation');
  });
}
for(const [label,origin,v,s] of [['historique',historical,version,scenario],['publiée',deterministic,{...version,publicationStatus:'PUBLISHED' as const},scenario],
  ['archivée',deterministic,version,{...scenario,status:'ARCHIVED' as const}],['inconnue',null,version,scenario]] as const) {
  test(`version ${label} : D4 inaccessible`,async()=>{const h=await screen(origin,v,s);assert(!h.child,'aucune revue');equal(h.backend.pending.length,3,'aucune lecture D4');});
}
for(const [status,code] of [[403,'PROJECT_PERMISSION_DENIED'],[409,'PROJECT_ROBOT_CATALOG_UNAVAILABLE'],[404,'SCENARIO_VERSION_NOT_FOUND'],[503,'DRAFT_SECURITY_UNAVAILABLE']] as const) {
  test(`lecture refusée ${code} : absence de contenu approuvable`,async()=>{
    const h=await screen(); assert(h.child?.session,'session'); h.child.session.load(); h.backend.fail(status,code); await tick(h.fixture);
    assert(!h.child.session.review,'aucun contenu'); assert(h.text().includes(code),'erreur explicite'); equal(h.backend.pending.length,4,'aucun retry');
  });
}
test('changement de projet pendant validation : annulation, reçu tardif ignoré',async()=>{
  const h=await loaded(); h.session.confirmed=true; h.child.validate(); const index=h.backend.pending.length-1;
  const key=(h.backend.pending[index].request.body as {idempotencyKey:string}).idempotencyKey;
  h.context.project$.next(otherProject); h.fixture.detectChanges(); assert(h.backend.pending[index].cancelled,'requête désabonnée');
  h.backend.respond(validation(key),index); await tick(h.fixture); assert(!h.text().includes('Validation métier confirmée'),'aucun reçu tardif');
  assert(!h.session.review&&!h.session.canPrepare,'session effacée');
});
test('changement de version pendant préparation : ancien reçu ignoré',async()=>{
  const h=await approved(); h.child.prepare(); const index=h.backend.pending.length-1;
  h.params.next(convertToParamMap({scenarioId:'s',versionId:'other'})); h.fixture.detectChanges(); h.backend.respond(preparation(),index); await tick(h.fixture);
  assert(!h.text().includes('Préparation confirmée'),'pas de succès tardif'); assert(h.backend.pending[index].cancelled,'annulé');
});
test('lecture obsolète après changement de scénario ne restaure pas une confirmation',async()=>{
  const h=await screen(); assert(h.child?.session,'session'); h.child.session.load(); const index=h.backend.pending.length-1;
  h.params.next(convertToParamMap({scenarioId:'other',versionId:'v'})); h.fixture.detectChanges(); h.backend.respond(review(),index); await tick(h.fixture);
  assert(!h.text().includes('Contenu présenté pour approbation'),'ancien contenu ignoré');
});
test('rechargement après validation : aucun audit ni POST restauré',async()=>{
  const h=await approved(); h.fixture.destroy(); TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] }); const next=await screen();
  assert(next.child?.session,'nouvelle session'); assert(!next.child.session.validation&&!next.child.session.preparation,'aucun audit inféré');
  equal(next.backend.pending.length,3,'aucune mutation ou lecture D4 automatique'); assert(!next.element.querySelector('.prepare-source'),'pas de préparation sans reçu');
});
test('source déjà présente après rechargement ne démontre aucun audit',async()=>{
  const h=await screen(deterministic,{...version,robotSource:'Source préexistante',robotSourceSha256:'f'.repeat(64)});
  assert(h.text().includes('Source préexistante'),'source serveur lisible'); assert(h.child?.session&&!h.child.session.validation&&!h.child.session.preparation,'aucun état inféré');
});
for(const anomaly of ['missing','hash','published']) {
  test(`lecture source ${anomaly} : pas de source confirmée ni nouveau POST`,async()=>{
    const h=await approved(); h.child.prepare(); h.backend.respond(preparation()); await tick(h.fixture); h.session.readSource();
    h.backend.respond({...version,robotSource:anomaly==='missing'?null:'Source',robotSourceSha256:anomaly==='hash'?'0'.repeat(64):'f'.repeat(64),publicationStatus:anomaly==='published'?'PUBLISHED':'DRAFT'}); await tick(h.fixture);
    assert(!h.session.sourceVersion,'source non affichée comme cohérente'); assert(h.session.sourceMessage,'incohérence visible'); equal(h.backend.pending.length,7,'pas de nouvelle préparation');
  });
}
test('GET source perdu : reçu conservé, nouvelle lecture manuelle sans POST',async()=>{
  const h=await approved(); h.child.prepare(); h.backend.respond(preparation()); await tick(h.fixture); h.session.readSource(); h.backend.fail(0,'REQUEST_FAILED'); await tick(h.fixture);
  assert(h.session.preparation&&!h.session.sourceVersion,'reçu conservé sans source supposée'); h.session.readSource();
  equal(h.backend.pending.at(-1)!.request.method,'GET','répétition uniquement de lecture');
});
test('audit D4 : seuls les deux POST autorisés, aucun appel IA, publication, exécution ou Runner',()=>{
  for(const request of allRequests) {
    assert(request.url.startsWith('/api/test-projects/'),'backend AI uniquement');
    assert(!/\/(analyze|previews|publish|executions|from-preview)(\/|$)/.test(request.url),'aucune autre mutation');
    if(request.method!=='GET')assert(request.method==='POST'&&/\/(business-validation|robot-source)$/.test(request.url),'POST limité');
  }
  equal(dom.window.localStorage.length,0,'aucun audit durable');equal(dom.window.sessionStorage.length,0,'aucun stockage de tentative');
});
function logicalReview(): ScenarioBusinessReview {
  const base = review();
  return { ...base, provenance: undefined, generationMode: 'DETERMINISTIC', deterministicProvenance: {
    schemaVersion: 2, id: 'logical-preview', projectId: 'p', actor: { id: 'actor', origin: 'SIMULATED' }, generationMode: 'DETERMINISTIC',
    createdAt: '2026-01-01T00:00:00Z', expiresAt: '2026-01-01T00:10:00Z', scenarioName: 'Élèves', businessDescription: null,
    structuredSteps: [{ capability: 'NAVIGATION', parameters: { route: '/eleves' } }], catalogConfigurationVersion: 1,
    catalogHash: 'b'.repeat(64), certificationManifestHash: null, certificationAttestationHash: null, certificationVerifiedAt: null, certificationExpiresAt: null,
    registryVersion: 'registry', mappingRulesetVersion: 'rules', integrityKeyId: 'key-v1',
    mapping: { projectId: 'p', catalogConfigurationVersion: 1, registryVersion: 'registry', mappingRulesetVersion: 'rules' }, assembly: structuredClone(assembly),
    logicalCatalog: { projectId: 'p', configurationVersion: 1, profile: { catalogVersion: '1.0', testSetupKeyword: 'Ouvrir', testTeardownKeyword: 'Fermer' },
      resources: [{ id: 'resource', relativePath: 'common.robot', importOrder: 0 }], keywords: [{ id: 'keyword', resourceId: 'resource', name: 'Ouvrir', arguments: [] }] }
  } };
}
test('revue logique schéma 2 sans attestation : affichage et validation explicite sans préparation technique', async () => {
  const h = await screen(); assert(h.child?.session, 'session');
  h.child.session.load(); h.backend.respond(logicalReview()); await tick(h.fixture);
  assert(h.child.session.review, 'preuve logique acceptée');
  assert(h.text().includes('Conception déterministe persistée') && h.text().includes('logical-preview'), 'contenu logique présenté');
  assert(h.text().includes('ne constitue pas une certification physique'), 'aucun état technique supposé');
  h.child.session.confirmed = true; h.child.validate();
  const request = h.backend.pending.at(-1)!.request;
  assert(request.url.endsWith('/business-validation'), 'validation métier seule');
  h.backend.respond(validation((request.body as { idempotencyKey: string }).idempotencyKey)); await tick(h.fixture);
  assert(h.child.session.validation, 'validation métier reçue');
  assert(!h.child.session.preparation, 'aucune préparation automatique');
});
for (const anomaly of ['version', 'project', 'snapshot', 'certification', 'mixed-proof', 'plan']) {
  test(`refuse une revue logique incohérente : ${anomaly}`, async () => {
    const h = await screen(); assert(h.child?.session, 'session');
    const body = logicalReview(), e = body.deterministicProvenance!;
    if (anomaly === 'version') e.catalogConfigurationVersion = 99;
    if (anomaly === 'project') e.projectId = 'other';
    if (anomaly === 'snapshot') e.logicalCatalog!.configurationVersion = 99;
    if (anomaly === 'certification') e.certificationAttestationHash = 'a'.repeat(64);
    if (anomaly === 'mixed-proof') body.provenance = review().provenance;
    if (anomaly === 'plan') body.plan.steps[0].arguments = ['/different'];
    h.child.session.load(); h.backend.respond(body); await tick(h.fixture);
    assert(!h.child.session.review && !h.child.session.canValidate, 'aucune approbation possible');
  });
}


function humanReview(): ScenarioBusinessReview {
  const result=logicalReview(), e=result.deterministicProvenance!;
  e.schemaVersion=3;e.structuredSteps=[];e.logicalCatalog=undefined;
  e.registryVersion='V4_CATALOG_SELECTION_1';e.mappingRulesetVersion='HUMAN_VALIDATED_CATALOG_1';
  e.mapping={...e.mapping,registryVersion:e.registryVersion,mappingRulesetVersion:e.mappingRulesetVersion};
  assert(e.assembly.status==='ASSEMBLED','assemblage de fixture');
  e.assembly={...e.assembly,registryVersion:e.registryVersion,mappingRulesetVersion:e.mappingRulesetVersion,
    traces:e.assembly.traces.map(t=>({...t,capabilityType:null,ruleId:'HUMAN_V4:00000000-0000-0000-0000-000000003001'}))};
  e.certificationAttestationHash='a'.repeat(64);e.certificationManifestHash='b'.repeat(64);
  e.certificationVerifiedAt='2026-01-01T00:00:00Z';e.certificationExpiresAt='2026-01-02T00:00:00Z';
  return result;
}
test('revue humaine schéma 3 conserve le contrôle explicite métier après compilation V4', async () => {
  const h=await screen();assert(h.child?.session,'session');h.child.session.load();h.backend.respond(humanReview());await tick(h.fixture);
  assert(h.child.session.review,'preuve humaine admissible à la revue');
  assert(h.text().includes('Associations humaines au catalogue V4'),'provenance humaine explicite');
  assert(!h.child.session.validation && !h.child.session.preparation,'aucune preuve métier copiée');
});
for(const anomaly of ['attestation','registry','logical-snapshot','trace','structured-capability']) test(`refuse preuve humaine incohérente : ${anomaly}`,async()=>{
  const h=await screen();assert(h.child?.session,'session');const body=humanReview(),e=body.deterministicProvenance!;
  if(anomaly==='attestation')e.certificationAttestationHash=null;
  if(anomaly==='registry')e.registryVersion='registry';
  if(anomaly==='logical-snapshot')e.logicalCatalog=logicalReview().deterministicProvenance!.logicalCatalog;
  if(anomaly==='trace')e.assembly.traces[0].capabilityType='NAVIGATION';
  if(anomaly==='structured-capability')e.structuredSteps=[{capability:'NAVIGATION',parameters:{route:'/eleves'}}];
  h.child.session.load();h.backend.respond(body);await tick(h.fixture);
  assert(!h.child.session.review && !h.child.session.canValidate,'preuve incohérente refusée');
});

function persistedAudits(receipts = [validation('persisted-key')], source: SourcePreparationReceipt | null = null) {
  return { projectId: 'p', scenarioId: 's', versionId: 'v', businessValidations: receipts, sourcePreparation: source };
}
function posts(h: Awaited<ReturnType<typeof screen>>): HttpRequest<unknown>[] {
  return h.backend.pending.filter(p => p.request.method === 'POST').map(p => p.request);
}
async function loadWithAudits(body: unknown) {
  const h = await screen(); assert(h.child?.session, 'session');
  h.backend.auditsBody = body;
  h.child.session.load(); h.backend.respond(logicalReview()); await tick(h.fixture);
  return { ...h, child: h.child, session: h.child.session };
}
test('rechargement schéma 2 : réutilise le reçu persistant exact sans créer de nouvelle approbation', async () => {
  const first = await approved(); const receipt = first.session.validation!;
  first.fixture.destroy(); TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] });
  const h = await loadWithAudits(persistedAudits([receipt]));
  assert(h.session.validationReused && h.session.canPrepare, 'approbation persistée réutilisable');
  equal(JSON.stringify(h.session.validation), JSON.stringify(receipt), 'reçu serveur conservé sans fabrication');
  assert(h.text().includes('déjà enregistrée et réutilisable'), 'état explicite');
  assert(!h.element.querySelector('.validate-business'), 'pas de deuxième confirmation requise');
  const button = h.element.querySelector('.prepare-source') as HTMLButtonElement;
  assert(button && !button.disabled, 'préparation disponible après relecture');
  h.session.confirmed = true; h.child.validate();
  equal(posts(h).length, 0, 'aucun POST de validation malgré une tentative');
  button.click(); button.click(); h.child.prepare();
  equal(posts(h).length, 1, 'double clic : un seul POST');
  equal(posts(h)[0].serializeBody(), JSON.stringify({ validationId: receipt.id, expectedContentHash: hash }), 'ID et empreinte persistés');
  h.backend.respond(preparation()); await tick(h.fixture);
  assert(h.session.preparation, 'préparation confirmée par le serveur');
  assert(posts(h).every(r => r.url.endsWith('/robot-source')), 'aucune approbation, publication ou exécution');
});
test('plusieurs approbations : conserve celle de la préparation existante pour son idempotence', async () => {
  const original = validation('original-key');
  const newer = { ...validation('new-key'), id: 'new-approval', validatedAt: '2026-10-24T12:00:00Z' };
  const h = await loadWithAudits(persistedAudits([original, newer], preparation()));
  equal(h.session.validation?.id, original.id, 'validation liée à la préparation existante');
  assert(!h.session.preparation, 'la lecture ne fabrique pas un succès du POST de préparation');
  h.child.prepare(); h.backend.fail(504, 'TIMEOUT'); await tick(h.fixture);
  const body = posts(h)[0].serializeBody();
  h.child.repeatPreparation(); h.child.repeatPreparation();
  equal(posts(h).length, 2, 'une seule répétition explicite');
  equal(posts(h)[1].serializeBody(), body, 'commande idempotente identique');
  h.backend.respond(preparation()); await tick(h.fixture);
  assert(h.session.preparation, 'reçu récupéré');
});
test('sans préparation : sélectionne le dernier reçu compatible, pas une approbation obsolète plus récente', async () => {
  const newer = { ...validation('new-key'), id: 'new-approval' };
  const stale = { ...validation('stale-key'), id: 'stale-approval', contentHash: '0'.repeat(64) };
  const h = await loadWithAudits(persistedAudits([validation('first-key'), newer, stale]));
  equal(h.session.validation?.id, newer.id, 'dernière validation du contenu courant');
  equal(posts(h).length, 0, 'lecture seule');
});
for (const kind of ['absent', 'stale']) {
  test(`validation persistée ${kind} : préparation bloquée, confirmation métier explicite nécessaire`, async () => {
    const receipts = kind === 'absent' ? [] : [{ ...validation('old-key'), contentHash: '0'.repeat(64) }];
    const h = await loadWithAudits(persistedAudits(receipts));
    assert(!h.session.validation && !h.session.canPrepare, 'aucune validation déduite');
    assert(h.text().includes('Une confirmation explicite est nécessaire'), 'explication');
    h.child.prepare(); h.child.validate(); equal(posts(h).length, 0, 'aucune mutation sans confirmation');
    h.session.confirmed = true; assert(h.session.canValidate, 'parcours explicite conservé');
    h.child.validate(); equal(posts(h).length, 1, 'validation uniquement sur demande');
  });
}
for (const anomaly of ['project', 'scenario', 'version', 'envelope', 'duplicate', 'missing', 'link']) {
  test(`audits persistés incohérents ${anomaly} : aucune validation ni préparation`, async () => {
    const body = persistedAudits();
    if (anomaly === 'project') body.businessValidations[0].projectId = 'other';
    if (anomaly === 'scenario') body.businessValidations[0].scenarioId = 'other';
    if (anomaly === 'version') body.businessValidations[0].versionId = 'other';
    if (anomaly === 'envelope') body.projectId = 'other';
    if (anomaly === 'duplicate') body.businessValidations.push(body.businessValidations[0]);
    if (anomaly === 'link') body.sourcePreparation = { ...preparation(), validationId: 'missing' };
    const h = await loadWithAudits(anomaly === 'missing' ? null : body);
    h.session.confirmed = true; h.child.validate(); h.child.prepare();
    assert(!h.session.canValidate && !h.session.canPrepare && !h.session.validationLookupDone, 'refus fermé');
    equal(posts(h).length, 0, 'pas de nouvelle approbation pour masquer un audit invalide');
  });
}
for (const status of [0, 403, 503]) {
  test(`lecture des audits indisponible HTTP ${status} : pas de nouvelle approbation par défaut`, async () => {
    const h = await screen(); assert(h.child?.session, 'session'); const s = h.child.session;
    h.backend.holdAudits = true; s.load(); h.backend.respond(logicalReview()); await tick(h.fixture);
    s.confirmed = true; h.child.validate(); h.child.prepare(); s.load();
    assert(s.validationLoading && !s.canValidate && !s.canPrepare, 'lecture en cours sans double requête');
    const request = h.backend.pending.at(-1)!.request;
    equal(request.method, 'GET', 'lecture seule');
    assert(request.url.endsWith('/preparation-audits') && request.body === null && request.headers.keys().length === 0, 'API existante sans identité cliente');
    h.backend.fail(status, 'REQUEST_FAILED'); await tick(h.fixture);
    assert(!s.validationLookupDone && !s.canValidate && !s.canPrepare, 'échec distinct de l’absence');
    equal(posts(h).length, 0, 'aucun POST automatique');
    s.load(); h.backend.respond(logicalReview()); await tick(h.fixture);
    h.backend.respond(persistedAudits()); await tick(h.fixture);
    assert(s.canPrepare && s.validationReused, 'relecture explicite récupère le reçu');
  });
}
test('quitter pendant la lecture des audits ignore le reçu tardif', async () => {
  const h = await screen(); assert(h.child?.session, 'session'); const s = h.child.session;
  h.backend.holdAudits = true; s.load(); h.backend.respond(logicalReview()); await tick(h.fixture);
  const index = h.backend.pending.length - 1;
  h.fixture.destroy(); h.backend.respond(persistedAudits(), index);
  assert(h.backend.pending[index].cancelled && !s.validation && !s.canPrepare, 'session abandonnée');
  equal(posts(h).length, 0, 'aucune mutation');
});
for (const code of ['CATALOG_CERTIFICATION_MISSING', 'CATALOG_CERTIFICATION_EXPIRED', 'BUSINESS_VALIDATION_STALE']) {
  test(`approbation réutilisée : refus serveur ${code} conservé`, async () => {
    const h = await loadWithAudits(persistedAudits()); h.child.prepare();
    h.backend.fail(409, code); await tick(h.fixture);
    assert(!h.session.preparation && !h.session.canPrepare && h.text().includes(code), 'aucun succès ni contournement');
    h.child.validate(); h.child.prepare();
    equal(posts(h).length, 1, 'pas de nouvelle approbation ou de retry implicite');
  });
}

let failures=0;
for(const {name,run} of tests){try{TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] }); await run();console.log(`PASS ${name}`);}catch(error){failures++;console.error(`FAIL ${name}`,error);}finally{TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] });}}
dom.window.close(); console.log(`D4 : ${tests.length} exécutés, ${tests.length-failures} réussis, ${failures} échoués, 0 ignoré`);
if(failures)throw new Error(`${failures} test(s) D4 en échec`);
