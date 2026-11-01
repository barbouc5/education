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
import { ScenarioPublicationComponent } from './scenario-publication.component';
import { ScenarioPublicationSession } from './scenario-publication.state';
import { ScenarioVersionMutationGate } from './scenario-version-mutation-gate';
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
  handle(request: HttpRequest<unknown>): Observable<HttpEvent<unknown>> {
    return new Observable(observer => {
      allRequests.push(request);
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
const preparedVersion={...version,robotSource:'Source serveur',robotSourceSha256:'f'.repeat(64)};
function audits(){return {projectId:'p',scenarioId:'s',versionId:'v',businessValidations:[validation('initial-key')],sourcePreparation:preparation()};}
function operation(state:'RESERVED'|'ARTIFACT_READY'|'PUBLISHED'='RESERVED'){
  return {reservation:{id:'operation',projectId:'p',scenarioId:'s',versionId:'v',actor:{id:'actor',origin:'SIMULATED'},requestHash:'a'.repeat(64),contentHash:hash,
    preparationHash:'b'.repeat(64),sourceSha256:'f'.repeat(64),sourceBytes:42,fileName:'opaque.robot',reservedAt:'2026-10-23T12:02:00Z'},state,publishedAt:state==='PUBLISHED'?'2026-10-23T12:03:00Z':null};
}
const publishedVersion={...preparedVersion,publicationStatus:'PUBLISHED' as const,publishedSuiteReference:'opaque.robot',publishedAt:'2026-10-23T12:03:00Z'};
async function screen(origin:unknown=deterministic,v=preparedVersion,s=scenario){
  const h=await mount(ScenarioVersionComponent);
  h.backend.respond(s,h.backend.index('/scenarios/s'));h.backend.respond(v,h.backend.index('/versions/v'));h.backend.respond(origin,h.backend.index('/provenance'));await tick(h.fixture);
  const child=h.fixture.debugElement.query(By.directive(ScenarioPublicationComponent))?.componentInstance as ScenarioPublicationComponent|undefined;
  return {...h,child,get session(){assert(child?.session,'session publication');return child.session;}};
}
function replyOperation(h:{backend:Backend},op:unknown){
  const i=h.backend.index('/publication-operation');if(op===null)h.backend.fail(404,'PUBLICATION_OPERATION_NOT_FOUND',i);else h.backend.respond(op,i);
}
async function initial(h:Awaited<ReturnType<typeof screen>>,op:unknown=null,a:unknown=audits()){
  h.backend.respond(a,h.backend.index('/preparation-audits'));replyOperation(h,op);await tick(h.fixture);
}
async function ready(op:unknown=null){const h=await screen();await initial(h,op);assert(h.session.loaded,'lectures prêtes');return h;}
async function reads(h:Awaited<ReturnType<typeof screen>>,op:unknown=null,v=preparedVersion,a:unknown=audits(),origin:unknown=deterministic){
  h.backend.respond(v,h.backend.index('/versions/v'));h.backend.respond(origin,h.backend.index('/provenance'));
  h.backend.respond(a,h.backend.index('/preparation-audits'));replyOperation(h,op);await tick(h.fixture);
  // Parent updates a changed version; the child then reloads its two independent archive reads.
  if(h.backend.pending.some(p=>!p.observer.closed&&p.request.url.endsWith('/preparation-audits')))await initial(h,op,a);
}
function postCount(h:{backend:Backend}){return h.backend.pending.filter(p=>p.request.method==='POST').length;}

test('chargement durable séparé, audits et opération sans publication automatique',async()=>{
  const h=await ready();equal(h.backend.pending.length,5,'version/scénario/provenance puis audits/V11');equal(postCount(h),0,'aucune mutation');
  assert(h.text().includes('Validations métier enregistrées')&&h.text().includes('approval'),'audit affiché');assert(h.text().includes('Aucune opération V11'),'absence explicite');
  assert(!h.session.confirmed&&!h.session.canRequest,'confirmation requise');assert(h.text().includes('ne prouvent ni l’approbation du contenu courant'),'pas d’approbation inférée');
});
test('audits multiples : tous les identifiants et empreintes sont affichés',async()=>{
  const h=await screen();const a=audits();a.businessValidations.push({...validation('other-key'),id:'other-approval',contentHash:'1'.repeat(64),validatedAt:'2026-10-23T12:01:00Z'});
  await initial(h,null,a);equal(h.element.querySelectorAll('.persisted-validations li').length,2,'deux audits');assert(h.text().includes('other-approval')&&h.text().includes('1'.repeat(64)),'empreinte propre');
});
test('aucun audit : source seule ne permet aucune publication',async()=>{
  const h=await screen();await initial(h,null,{projectId:'p',scenarioId:'s',versionId:'v',businessValidations:[],sourcePreparation:null});
  assert(h.session.loaded,'lecture connue');assert(!h.element.querySelector('.publish-version'),'action absente');h.session.confirmed=true;h.child!.publish();equal(postCount(h),0,'aucun POST');
});
test('confirmation explicite et POST sans aucun corps, double clic bloqué',async()=>{
  const h=await ready();h.child!.publish();equal(postCount(h),0,'pas avant confirmation');
  const check=h.element.querySelector('app-scenario-publication input') as HTMLInputElement;check.click();h.fixture.detectChanges();
  h.child!.publish();h.child!.publish();equal(postCount(h),1,'un seul POST');
  const r=h.backend.pending.find(p=>p.request.method==='POST')!.request;equal(r.url,'/api/test-projects/p/scenarios/s/versions/v/publish','URL réelle');
  equal(r.body,null,'body Angular null');equal(r.serializeBody(),null,'aucun corps HTTP, pas de {}');equal(r.headers.get('X-EduPilot-Admin-Token'),null,'aucun jeton navigateur');
  assert(!h.text().includes('Version effectivement PUBLISHED'),'aucun succès optimiste');
});
for(const state of ['RESERVED','ARTIFACT_READY','PUBLISHED'] as const){
  test(`état V11 ${state} relu après rechargement sans POST`,async()=>{
    const h=await screen(deterministic,state==='PUBLISHED'?publishedVersion:preparedVersion);await initial(h,operation(state));
    assert(h.session.loaded,'état cohérent');equal(h.session.operation?.state,state,'pas de statut inventé');equal(h.session.published,state==='PUBLISHED','publication confirmée seulement au terme');
    equal(postCount(h),0,'pas de reprise au chargement');
  });
}
test('réponse au POST : relecture obligatoire et confirmation croisée de PUBLISHED',async()=>{
  const h=await ready();h.session.confirmed=true;h.child!.publish();h.backend.respond(publishedVersion);await tick(h.fixture);
  assert(h.session.loading&&!h.session.published,'attend les GET');await reads(h,operation('PUBLISHED'),publishedVersion);
  assert(h.session.published,'version et V11 confirment');assert(h.text().includes('Version effectivement PUBLISHED'),'succès confirmé');
  equal((h.component.view.kind==='ready'?h.component.view.version.publicationStatus:''),'PUBLISHED','page version actualisée');
  assert(!h.element.querySelector('app-business-review'),'D4 retiré après publication');equal(postCount(h),1,'aucun nouveau POST');
});
for(const [status,code] of [[0,'REQUEST_FAILED'],[503,'PUBLICATION_RECOVERABLE'],[502,'HTTP_ERROR'],[504,'TIMEOUT']] as const){
  test(`résultat ambigu ${status}/${code} : relecture puis reprise explicite`,async()=>{
    const h=await ready();h.session.confirmed=true;h.child!.publish();h.backend.fail(status,code);await tick(h.fixture);
    assert(h.session.loading,'relecture automatique seulement');equal(postCount(h),1,'aucun retry POST');await reads(h,operation('RESERVED'));
    assert(!h.session.published&&!h.session.confirmed,'aucun succès ni reconfirmation implicite');assert(h.text().includes(code),'erreur conservée');
    h.child!.publish();equal(postCount(h),1,'confirmation nouvelle nécessaire');h.session.confirmed=true;h.child!.publish();equal(postCount(h),2,'reprise demandée explicitement');
  });
}
test('réponse perdue mais publication terminée : succès uniquement après les GET',async()=>{
  const h=await ready();h.session.confirmed=true;h.child!.publish();h.backend.fail(0,'REQUEST_FAILED');await tick(h.fixture);
  await reads(h,operation('PUBLISHED'),publishedVersion);assert(h.session.published,'résultat serveur récupéré');equal(postCount(h),1,'aucun retry');
});
test('réponse POST mal formée ne fabrique pas PUBLISHED',async()=>{
  const h=await ready();h.session.confirmed=true;h.child!.publish();h.backend.respond({publicationStatus:'PUBLISHED'});await tick(h.fixture);
  await reads(h,null);assert(!h.session.published,'seuls les GET font foi');equal(postCount(h),1,'pas de relance');
});
test('relecture perdue après POST : aucune reprise sans lectures fiables',async()=>{
  const h=await ready();h.session.confirmed=true;h.child!.publish();h.backend.fail(504,'TIMEOUT');await tick(h.fixture);
  h.backend.fail(0,'REQUEST_FAILED',h.backend.index('/versions/v'));await tick(h.fixture);assert(!h.session.loaded&&!h.session.canRequest,'blocage sûr');equal(postCount(h),1,'aucun POST supplémentaire');
});
for(const [status,code,eligibility] of [[401,'ADMIN_TOKEN_INVALID',undefined],[403,'PROJECT_PERMISSION_DENIED',undefined],[409,'PUBLICATION_IDEMPOTENCY_CONFLICT',undefined],
  [409,'PUBLICATION_ARTIFACT_CONFLICT',undefined],[409,'SOURCE_PREPARATION_INTEGRITY_INVALID',undefined],[409,'PROJECT_ROBOT_CATALOG_UNAVAILABLE','CERTIFICATION_EXPIRED']] as const){
  test(`refus ${code} : erreur affichée, relecture et pas de reprise aveugle`,async()=>{
    const h=await ready();h.session.confirmed=true;h.child!.publish();h.backend.pending.at(-1)!.observer.error(new HttpErrorResponse({status,error:{code,message:'Refus serveur',catalogEligibilityStatus:eligibility}}));await tick(h.fixture);
    await reads(h,null);assert(h.text().includes(code)&&h.text().includes('Refus serveur'),'détails préservés');if(eligibility)assert(h.text().includes(eligibility),'V4');
    h.session.confirmed=true;h.child!.publish();equal(postCount(h),1,'refus bloque nouvelle mutation');assert(h.session.blockedByServer,'refus non masqué par GET');
  });
}
for(const [suffix,status,code] of [['/preparation-audits',409,'BUSINESS_VALIDATION_INTEGRITY_INVALID'],['/preparation-audits',403,'PROJECT_PERMISSION_DENIED'],
  ['/publication-operation',409,'PUBLICATION_OPERATION_INTEGRITY_INVALID'],['/publication-operation',404,'SCENARIO_VERSION_NOT_FOUND'],['/preparation-audits',503,'SERVICE_UNAVAILABLE']] as const){
  test(`lecture ${code} : pas de résultat vide par défaut`,async()=>{
    const h=await screen();h.backend.fail(status,code,h.backend.index(suffix));await tick(h.fixture);assert(!h.session.loaded&&!h.session.canRequest,'non admissible');assert(h.text().includes(code),'erreur explicite');equal(postCount(h),0,'aucun POST');
  });
}
for(const anomaly of ['null','scope','duplicate','link','hash','missingField']){
  test(`audits ${anomaly} incohérents refusés`,async()=>{
    const h=await screen();const a=audits();if(anomaly==='scope')a.projectId='other';if(anomaly==='duplicate')a.businessValidations.push({...a.businessValidations[0]});
    if(anomaly==='link')a.sourcePreparation.validationId='missing';if(anomaly==='hash')a.sourcePreparation.sourceSha256='bad';if(anomaly==='missingField')delete (a as unknown as Record<string,unknown>).sourcePreparation;
    await initial(h,null,anomaly==='null'?null:a);assert(!h.session.loaded&&!h.session.canRequest,'aucune classification valide');
  });
}
for(const anomaly of ['state','scope','timestamp','source','versionPublishedWithoutOperation','operationPublishedWithDraft']){
  test(`V11 ${anomaly} incohérent refusé`,async()=>{
    const h=await screen(deterministic,anomaly==='versionPublishedWithoutOperation'?publishedVersion:preparedVersion);
    const op:Record<string,unknown>=operation();if(anomaly==='state')op.state='PUBLICATION_RECOVERABLE';if(anomaly==='scope')(op.reservation as Record<string,unknown>).versionId='other';
    if(anomaly==='timestamp')op.publishedAt='2026-10-23T12:03:00Z';if(anomaly==='source')(op.reservation as Record<string,unknown>).sourceSha256='0'.repeat(64);
    await initial(h,anomaly==='versionPublishedWithoutOperation'?null:anomaly==='operationPublishedWithDraft'?operation('PUBLISHED'):op);
    assert(!h.session.loaded&&!h.session.published,'aucun faux PUBLISHED');
  });
}
test('verrou D4/D5 : validation en cours empêche publication et inversement',async()=>{
  const h=await ready();const business=h.fixture.debugElement.query(By.directive(BusinessReviewComponent)).componentInstance as BusinessReviewComponent;
  business.session!.load();h.backend.respond(review());await tick(h.fixture);
  // D4 now checks persisted approvals before allowing a new explicit validation.
  h.backend.respond({projectId:'p',scenarioId:'s',versionId:'v',businessValidations:[],sourcePreparation:null},h.backend.index('/preparation-audits'));
  await tick(h.fixture);business.session!.confirmed=true;business.validate();
  h.session.confirmed=true;h.child!.publish();equal(postCount(h),1,'publication bloquée par validation');
  const key=(h.backend.pending.at(-1)!.request.body as {idempotencyKey:string}).idempotencyKey;h.backend.respond(validation(key));await tick(h.fixture);
  h.child!.publish();equal(postCount(h),2,'publication après validation terminée');business.prepare();equal(postCount(h),2,'préparation bloquée pendant publication');
});
test('changement de projet pendant POST : réponse tardive ne restaure rien',async()=>{
  const h=await ready();h.session.confirmed=true;h.child!.publish();const old=h.backend.pending.length-1;
  h.context.project$.next(otherProject);h.fixture.detectChanges();h.backend.respond(publishedVersion,old);await tick(h.fixture);
  assert(h.backend.pending[old].cancelled,'annulation');assert(!h.text().includes('Version effectivement PUBLISHED'),'ancien résultat ignoré');equal(postCount(h),1,'aucun retry');
});
test('changement de version pendant lectures : audits tardifs ignorés',async()=>{
  const h=await screen();const old=h.backend.index('/preparation-audits');h.params.next(convertToParamMap({scenarioId:'s',versionId:'other'}));h.fixture.detectChanges();
  h.backend.respond(audits(),old);await tick(h.fixture);assert(!h.text().includes('Validations métier enregistrées'),'pas de données de contexte précédent');
});
for(const origin of [historical,null]){
  test(`provenance ${origin?.kind??'inconnue'} : aucun parcours de publication`,async()=>{
    const h=await screen(origin);assert(!h.child,'aucune section');equal(h.backend.pending.length,3,'pas de GET audits pour origine non déterministe');equal(postCount(h),0,'aucun POST');
  });
}
test('scénario archivé : audits lisibles, aucune demande de publication',async()=>{
  const h=await screen(deterministic,preparedVersion,{...scenario,status:'ARCHIVED'});await initial(h,operation('RESERVED'));
  assert(h.session.loaded,'archives consultables');h.session.confirmed=true;h.child!.publish();equal(postCount(h),0,'pas de mutation archivée');
});
test('rechargement de page relit les quatre ressources durables',async()=>{
  const h=await ready(operation('ARTIFACT_READY'));h.fixture.destroy();TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] });const next=await ready(operation('ARTIFACT_READY'));
  equal(next.session.operation?.state,'ARTIFACT_READY','opération relue');assert(next.session.audits?.sourcePreparation,'audit relu');equal(postCount(next),0,'aucune reprise implicite');
});
test('contrat audits : URL encodée et GET sans corps ou jeton',async()=>{
  const backend=new Backend(),api=new RobotScenarioWorkflowApiService(new HttpClient(backend));const result=firstValueFrom(api.getPreparationAudits('p /?','s /?','v /?'));
  const request=backend.pending[0].request;equal(request.url,'/api/test-projects/p%20%2F%3F/scenarios/s%20%2F%3F/versions/v%20%2F%3F/preparation-audits','URL encodée');
  equal(request.method,'GET','méthode');equal(request.serializeBody(),null,'aucun corps');equal(request.headers.keys().length,0,'aucun secret global');backend.respond({businessValidations:[],sourcePreparation:null});await result;
});
test('audit D5 : pas de publication automatique, pas d’exécution, IA ou Runner',()=>{
  for(const r of allRequests){assert(r.url.startsWith('/api/test-projects/'),'backend AI seulement');if(r.method!=='GET')assert(r.method==='POST'&&/\/(publish|business-validation)$/.test(r.url),'POST limité aux actions testées D4/D5');
    assert(!/\/(analyze|previews|executions|robot-source)(\/|$)/.test(r.url),'aucune autre action');}
  equal(dom.window.localStorage.length,0,'aucun stockage de publication');equal(dom.window.sessionStorage.length,0,'aucun audit persistant côté client');
});
let failures=0;
for(const {name,run} of tests){try{TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] }); await run();console.log(`PASS ${name}`);}catch(error){failures++;console.error(`FAIL ${name}`,error);}finally{TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] });}}
dom.window.close();console.log(`D5 : ${tests.length} exécutés, ${tests.length-failures} réussis, ${failures} échoués, 0 ignoré`);
if(failures)throw new Error(`${failures} test(s) D5 en échec`);
