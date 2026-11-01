import 'zone.js/node';
import '@angular/compiler';
import { securityContextFixtureProvider } from '../../core/testing/security-context.fixture';
import { JSDOM } from 'jsdom';
import { Type } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject, Observable, Subject, of } from 'rxjs';
import { ProjectContextService } from '../../core/services/project-context.service';
import { TestProjectService } from '../../core/services/test-project.service';
import { VersionedRobotExecutionApiService } from '../../core/services/versioned-robot-execution-api.service';
import { RobotWorkflowHttpError } from '../../core/services/robot-workflow-http';
import { VersionExecutionPanelComponent } from './version-execution-panel.component';
import { ExecutionDetailComponent } from './execution-detail.component';
import { verifyReportBlob } from './verified-report';
import { EXECUTION_REFRESH_TICKS } from './execution-tracking.service';
import { BrowserDynamicTestingModule, platformBrowserDynamicTesting } from '@angular/platform-browser-dynamic/testing';
import { TestEnvironment, TestProject } from '../../core/models/project.models';
import { VersionedRobotExecution } from '../../core/models/versioned-robot-execution.models';

const dom=new JSDOM('<!doctype html><html><head><base href="/"></head><body></body></html>',{url:'http://edupilot.test/'});
for(const name of ['window','document','navigator','Node','Element','HTMLElement','HTMLInputElement','Event','KeyboardEvent','MouseEvent','Document','getComputedStyle'] as const)
  Object.defineProperty(globalThis,name,{configurable:true,value:dom.window[name]});
TestBed.initTestEnvironment(BrowserDynamicTestingModule,platformBrowserDynamicTesting());
const tests:{name:string;run:()=>void|Promise<void>}[]=[];
function test(name:string,run:()=>void|Promise<void>){tests.push({name,run});}
function assert(value:unknown,message:string):asserts value{if(!value)throw new Error(message);}
function equal(actual:unknown,expected:unknown,message:string){assert(Object.is(actual,expected),`${message}: ${String(actual)} !== ${String(expected)}`);}
async function tick<T>(fixture?:ComponentFixture<T>){await new Promise<void>(resolve=>setTimeout(resolve,0));fixture?.detectChanges();}
const project:TestProject={id:'p',technicalKey:'p',name:'Projet',description:null,applicationType:'WEB',active:true,robotConfigured:true,projectRevision:1,configurationVersion:1};
const env:TestEnvironment={id:'env',projectId:'p',code:'LOCAL',name:'Local',browserBaseUrl:'http://browser',runnerBaseUrl:'http://runner-secret',active:true};
function execution(id='execution'):VersionedRobotExecution{return {id,projectId:'p',scenarioVersionId:'v',environmentId:'env',runnerExecutionId:'runner',status:'QUEUED',queuedAt:'2026-10-23T10:00:00Z',startedAt:null,finishedAt:null,exitCode:null,errorMessage:null,createdAt:'2026-10-23T10:00:00Z',updatedAt:'2026-10-23T10:00:00Z',replayedFromExecutionId:null};}
async function mount<T>(component:Type<T>, api:Record<string,unknown>, environments:TestEnvironment[]=[env,{...env,id:'inactive',active:false},{...env,id:'foreign',projectId:'other'}],readOnly=false,cold=false){
  const project$=new BehaviorSubject<TestProject|undefined>(cold?undefined:project),environment$=new BehaviorSubject<TestEnvironment|undefined>(env);
  const projects$=new BehaviorSubject<TestProject[]>(cold?[]:[project]);
  const context={project$,projects$,environment$,selectProject:(value:TestProject|undefined)=>project$.next(value)};
  const refreshTicks=new Subject<number>();
  let environmentCalls=0;const envApi={listEnvironments:()=>{environmentCalls++;return of(environments);},getAdminToken:()=> 'test-token'};
  const paramMap=new BehaviorSubject(convertToParamMap({executionId:'execution'})),queryParamMap=new BehaviorSubject(convertToParamMap({projectId:'p'}));
  TestBed.configureTestingModule({imports:[component],providers:[provideRouter([]),{provide:EXECUTION_REFRESH_TICKS,useValue:refreshTicks},{provide:ProjectContextService,useValue:context},{provide:TestProjectService,useValue:envApi},{provide:VersionedRobotExecutionApiService,useValue:api},
    {provide:ActivatedRoute,useValue:{paramMap,queryParamMap,snapshot:{paramMap:convertToParamMap({executionId:'execution'}),queryParamMap:convertToParamMap({projectId:'p'})}}}]});
  const fixture=TestBed.createComponent(component);if(component===VersionExecutionPanelComponent)fixture.componentRef.setInput('projectId','p'),fixture.componentRef.setInput('scenarioId','s'),fixture.componentRef.setInput('versionId','v'),fixture.componentRef.setInput('readOnly',readOnly);
  fixture.detectChanges();await tick(fixture);return {fixture,context,envApi,refreshTicks,paramMap,queryParamMap,environmentCalls:()=>environmentCalls,element:fixture.nativeElement as HTMLElement,text:()=>((fixture.nativeElement as HTMLElement).textContent??'')};
}
function chooseEnvironment(element: HTMLElement, id = env.id): void {
  const select = element.querySelector('[id^="run-environment-"]') as HTMLSelectElement;
  select.value = id; select.dispatchEvent(new dom.window.Event('change', { bubbles: true }));
}

test('version panel loads only project active environments and never renders the Runner URL',async()=>{
  const api={listForScenario:()=>of([execution(),{...execution('other-version'),scenarioVersionId:'v2'}]),start:()=>of(execution())};
  const h=await mount(VersionExecutionPanelComponent,api);equal(h.element.querySelectorAll('select option').length,2,'one active choice plus placeholder');
  equal((h.fixture.componentInstance as VersionExecutionPanelComponent).environmentId,'','ancienne sélection globale ignorée');
  assert(!h.text().includes('runner-secret'),'Runner URL absent');equal(h.element.querySelectorAll('button').length,1,'only explicit start action');
  const historyLink=h.element.querySelector('a[href]') as HTMLAnchorElement;assert(historyLink,'persisted execution detail link exists');
  assert(historyLink.getAttribute('href')?.includes('/execution-history/execution?projectId=p&scenarioId=s&versionId=v'),'report detail link carries Workflow Center return context');
});
test('historical published version exposes execution history read-only without environment lookup or launch controls',async()=>{
  let starts=0;const h=await mount(VersionExecutionPanelComponent,{listForScenario:()=>of([execution()]),start:()=>{starts++;return of(execution());}},[env],true);
  equal(h.environmentCalls(),0,'no environment lookup for archive consultation');
  assert(h.text().includes('lecture seule'),'read-only status disclosed');
  assert(h.text().includes('execution — QUEUED'),'persisted execution is visible');
  equal(h.element.querySelectorAll('select').length,0,'no environment selector');
  equal(h.element.querySelectorAll('input[type=checkbox]').length,0,'no launch confirmation');
  equal(h.element.querySelectorAll('button').length,0,'no start or retry action');equal(starts,0,'no Runner start');h.fixture.destroy();
});
test('absence of an active server environment blocks execution',async()=>{
  let calls=0;const h=await mount(VersionExecutionPanelComponent,{listForScenario:()=>of([]),start:()=>{calls++;return of(execution());}},[]);
  assert(h.text().includes('Aucun environnement actif'),'explicit unavailable state');assert((h.element.querySelector('button') as HTMLButtonElement).disabled,'start disabled');equal(calls,0,'no execution request');h.fixture.destroy();
});
test('execution requires confirmation and one explicit submission with an idempotency key',async()=>{
  const request=new Subject<VersionedRobotExecution>();let calls=0;let payload:Record<string,string>|undefined;
  const api={listForScenario:()=>of([]),start:(_p:string,_s:string,_v:string,body:Record<string,string>)=>{calls++;payload=body;return request.asObservable();}};
  const h=await mount(VersionExecutionPanelComponent,api);const button=h.element.querySelector('button') as HTMLButtonElement;
  button.click();equal(calls,0,'confirmation required');equal(button.disabled,true,'environment choice required');chooseEnvironment(h.element);h.fixture.detectChanges();
  const checkbox=h.element.querySelector('input[type=checkbox]') as HTMLInputElement;checkbox.click();h.fixture.detectChanges();button.click();button.click();
  equal(calls,1,'double click blocked');equal(payload?.environmentId,'env','server environment id');assert(typeof payload?.idempotencyKey==='string'&&payload.idempotencyKey.length>0,'key present');
  request.next(execution());request.complete();await tick(h.fixture);assert(h.text().includes('Reçu serveur reçu'),'only receipt confirms');h.fixture.destroy();
});
test('timeout never retries automatically and explicit same-intent retry retains idempotency key',async()=>{
  const requests:Subject<VersionedRobotExecution>[]=[];const payloads:Record<string,string>[]=[];let listCalls=0;
  const api={listForScenario:()=>{listCalls++;return of([execution('possible-persisted')]);},start:(_p:string,_s:string,_v:string,body:Record<string,string>)=>{payloads.push(body);const subject=new Subject<VersionedRobotExecution>();requests.push(subject);return subject.asObservable();}};
  const h=await mount(VersionExecutionPanelComponent,api);chooseEnvironment(h.element);h.fixture.detectChanges();(h.element.querySelector('input[type=checkbox]') as HTMLInputElement).click();h.fixture.detectChanges();
  (h.element.querySelector('button') as HTMLButtonElement).click();requests[0].error(new RobotWorkflowHttpError(504,'RUNNER_TIMEOUT','timeout'));await tick(h.fixture);
  equal(requests.length,1,'no automatic retry');equal(listCalls,2,'persisted history is re-read');assert(h.text().includes('incertain'),'ambiguous state');assert(!h.text().includes('Reçu serveur reçu'),'no start success inferred from list');
  const retry=[...h.element.querySelectorAll('button')].find(b=>b.textContent?.includes('même demande'))!;retry.click();equal(requests.length,2,'manual retry only');equal(payloads[0].idempotencyKey,payloads[1].idempotencyKey,'same stable key');
  requests[1].next(execution());requests[1].complete();await tick(h.fixture);h.fixture.destroy();
});
test('permission and V4 refusals remain server errors without a success receipt',async()=>{
  for(const [status,code] of [[403,'PROJECT_PERMISSION_DENIED'],[409,'PROJECT_ROBOT_CATALOG_UNAVAILABLE']] as const){
    const api={listForScenario:()=>of([]),start:()=>new Observable<VersionedRobotExecution>(subscriber=>subscriber.error(new RobotWorkflowHttpError(status,code,code)))};
    const h=await mount(VersionExecutionPanelComponent,api);chooseEnvironment(h.element);h.fixture.detectChanges();(h.element.querySelector('input[type=checkbox]') as HTMLInputElement).click();h.fixture.detectChanges();
    (h.element.querySelector('button') as HTMLButtonElement).click();await tick(h.fixture);assert(h.text().includes(code),`server error ${code} visible`);assert(!h.text().includes('Reçu serveur reçu'),'no success claimed');h.fixture.destroy();TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] });
  }
});
test('project change clears prior execution receipts and blocks stale responses',async()=>{
  const pending=new Subject<VersionedRobotExecution>();const api={listForScenario:()=>of([execution()]),start:()=>pending.asObservable()};
  const h=await mount(VersionExecutionPanelComponent,api);assert(h.text().includes('execution'),'initial scenario records');
  h.context.project$.next({...project,id:'other'});h.fixture.detectChanges();assert(!h.text().includes('execution'),'old records cleared');pending.next(execution('late'));pending.complete();await tick(h.fixture);assert(!h.text().includes('late'),'stale receipt ignored');h.fixture.destroy();
});
test('execution detail shows persisted status and never inserts downloaded HTML into the document',async()=>{
  const evil='<script>document.body.dataset.pwned="1"</script>';const metadata={id:'r',executionId:'execution',reportType:'REPORT_HTML' as const,fileReference:'opaque',sha256:'a'.repeat(64),byteSize:evil.length,createdAt:'2026-10-23T10:00:00Z'};
  const api={get:()=>of(execution()),reports:()=>of([metadata]),refresh:()=>of(execution()),getReport:()=>of(new Blob([evil],{type:'text/html'})),replay:()=>of({...execution('replay'),replayedFromExecutionId:'execution'})};
  const h=await mount(ExecutionDetailComponent,api);assert(h.text().includes('QUEUED'),'server status');assert(!h.element.querySelector('script'),'HTML not rendered');
  equal(h.element.querySelector('iframe'),null,'no privileged iframe');h.fixture.destroy();
});
test('execution replay requires explicit confirmation and keeps one key across an ambiguous retry',async()=>{
  const source={...execution(),status:'FAILED' as const};const requests:Subject<VersionedRobotExecution>[]=[];const bodies:Record<string,string>[]=[];
  const api={get:()=>of(source),reports:()=>of([]),refresh:()=>of(source),getReport:()=>of(new Blob()),replay:(_p:string,_id:string,body:Record<string,string>)=>{bodies.push(body);const s=new Subject<VersionedRobotExecution>();requests.push(s);return s.asObservable();}};
  const previous=globalThis.confirm;globalThis.confirm=()=>true;
  try{const h=await mount(ExecutionDetailComponent,api);const button=[...h.element.querySelectorAll('button')].find(b=>b.textContent?.includes('Rejouer explicitement'))!;assert(button,'failed status exposes an explicit replay');button.click();equal(requests.length,1,'one replay POST');assert(Object.keys(bodies[0]).join(',')==='idempotencyKey','payload contains only idempotency key');
    requests[0].error(new RobotWorkflowHttpError(504,'RUNNER_TIMEOUT','timeout'));await tick(h.fixture);const retry=[...h.element.querySelectorAll('button')].find(b=>b.textContent?.includes('même clé'))!;retry.click();equal(requests.length,2,'manual retry');equal(bodies[0].idempotencyKey,bodies[1].idempotencyKey,'replay request key stable');
    h.fixture.destroy();
  }finally{globalThis.confirm=previous;}
});
test('execution route/project change ignores the previous detail response',async()=>{
  const pending=new Subject<VersionedRobotExecution>();const api={get:()=>pending.asObservable(),reports:()=>of([]),refresh:()=>of(execution()),getReport:()=>of(new Blob()),replay:()=>of(execution())};
  const h=await mount(ExecutionDetailComponent,api);h.context.project$.next({...project,id:'other'});pending.next(execution('late'));pending.complete();await tick(h.fixture);assert(!h.text().includes('late'),'stale detail hidden');assert(h.text().includes('projet correspondant'),'new project context shown');h.fixture.destroy();
});
test('report size and SHA-256 mismatch are rejected',async()=>{
  const blob=new Blob(['trusted report']);const digest=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',await blob.arrayBuffer()))).map(n=>n.toString(16).padStart(2,'0')).join('');
  await verifyReportBlob(blob,{byteSize:blob.size,sha256:digest});
  let mismatch='';try{await verifyReportBlob(blob,{byteSize:blob.size+1,sha256:digest});}catch(e){mismatch=(e as Error).message;}equal(mismatch,'REPORT_SIZE_MISMATCH','size checked');
  mismatch='';try{await verifyReportBlob(blob,{byteSize:blob.size,sha256:'0'.repeat(64)});}catch(e){mismatch=(e as Error).message;}equal(mismatch,'REPORT_DIGEST_MISMATCH','digest checked');
});

for(const statuses of [['RUNNING','PASSED'],['PASSED'],['FAILED'],['UNKNOWN']] as const){
  test(`detail follows QUEUED -> ${statuses.join(' -> ')} and stops at the real terminal status`,async()=>{
    let refreshes=0,reports=0;const options:unknown[]=[];
    const metadata={id:'r',executionId:'execution',reportType:'OUTPUT_XML',fileReference:'opaque',sha256:'a'.repeat(64),byteSize:12,createdAt:'2026-10-29T12:10:09Z'};
    const h=await mount(ExecutionDetailComponent,{
      get:()=>of(execution()),reports:()=>{reports++;return of(refreshes===statuses.length?[metadata]:[]);},
      refresh:(p:string,id:string,headers:unknown)=>{equal(p,'p','project retained');equal(id,'execution','execution retained');options.push(headers);
        const status=statuses[refreshes++];return of({...execution(),status,exitCode:status==='PASSED'?0:status==='FAILED'?1:null});}
    });
    equal(refreshes,0,'GET alone does not refresh');
    for(const status of statuses){h.refreshTicks.next(1);await tick(h.fixture);equal(h.fixture.componentInstance.execution?.status,status,'only received status rendered');}
    h.refreshTicks.next(2);equal(refreshes,statuses.length,'no refresh after terminal');equal(reports,2,'metadata reloaded after terminal');
    assert(h.text().includes('OUTPUT_XML'),'persisted metadata visible');
    assert(options.every(o=>o === undefined),'no browser administrative credential on refresh');
    h.fixture.destroy();
  });
}
test('UNKNOWN reloaded from the server remains terminal without any refresh or launch',async()=>{
  let calls=0;const h=await mount(ExecutionDetailComponent,{get:()=>of({...execution(),status:'UNKNOWN'}),reports:()=>of([]),refresh:()=>{calls++;return of(execution());}});
  h.refreshTicks.next(1);equal(calls,0,'UNKNOWN never polled');assert(h.text().includes('UNKNOWN'),'server status retained');h.fixture.destroy();
});
test('tracking the launch receipt updates the panel without another start or replay',async()=>{
  let starts=0,refreshes=0;const h=await mount(VersionExecutionPanelComponent,{
    listForScenario:()=>of([]),start:()=>{starts++;return of(execution());},
    refresh:()=>{refreshes++;return of({...execution(),status:'PASSED'});}
  });
  chooseEnvironment(h.element);h.fixture.componentInstance.confirmed=true;h.fixture.componentInstance.start();await tick(h.fixture);
  assert(h.text().includes('QUEUED'),'queued receipt visible');h.refreshTicks.next(1);await tick(h.fixture);
  assert(h.text().includes('PASSED'),'real terminal status visible');h.refreshTicks.next(2);
  equal(starts,1,'only explicit start');equal(refreshes,1,'one refresh then stop');h.fixture.destroy();
});
test('detail reload resolves its linked project and execution from the URL after project loading',async()=>{
  let gets=0;const h=await mount(ExecutionDetailComponent,{get:()=>{gets++;return of({...execution(),status:'PASSED'});},reports:()=>of([])},[env],false,true);
  equal(gets,0,'no request without project context');h.context.projects$.next([project]);await tick(h.fixture);
  equal(h.context.project$.value?.id,'p','linked project restored');assert(h.text().includes('PASSED'),'persisted status restored without launch');h.fixture.destroy();
});
for(const [status,code,message] of [[401,'ADMIN_TOKEN_INVALID','Authentification refusée'],[403,'PROJECT_PERMISSION_DENIED','Accès refusé par le serveur'],[404,'EXECUTION_NOT_FOUND','introuvable'],[500,'INTERNAL_ERROR','Opération indisponible'],[502,'RUNNER_UNAVAILABLE','Opération indisponible']] as const){
  test(`HTTP ${status} while reading detail retains its actual diagnostic`,async()=>{
    const h=await mount(ExecutionDetailComponent,{get:()=>new Observable(s=>s.error(new RobotWorkflowHttpError(status,code,'error'))),reports:()=>of([])});
    assert(h.text().includes(message),'specific message');assert(h.text().includes(code),'server code retained');
    if(status!==403)assert(!h.text().includes('Accès refusé'),'not a project denial');h.fixture.destroy();
  });
}
test('report metadata denial cannot hide a readable execution or prevent tracking',async()=>{
  let reports=0;const h=await mount(ExecutionDetailComponent,{
    get:()=>of(execution()),reports:()=>{reports++;return reports===1?new Observable(s=>s.error(new RobotWorkflowHttpError(403,'PROJECT_PERMISSION_DENIED','denied'))):of([]);},
    refresh:()=>of({...execution(),status:'PASSED'})
  });
  assert(h.text().includes('QUEUED'),'execution remains readable');assert(h.text().includes('Métadonnées des rapports : Accès refusé'),'report denial scoped to reports');
  h.refreshTicks.next(1);await tick(h.fixture);assert(h.text().includes('PASSED'),'status updated despite metadata failure');equal(reports,2,'metadata fetched again at terminal');h.fixture.destroy();
});
test('refresh denial stops automatic retries and manual refresh can resume with existing credentials',async()=>{
  let calls=0;const h=await mount(ExecutionDetailComponent,{
    get:()=>of(execution()),reports:()=>of([]),refresh:(_p:string,_id:string,options?:{adminToken?:string})=>{
      equal(options?.adminToken,undefined,'no browser administrative credential');calls++;
      return calls===1?new Observable(s=>s.error(new RobotWorkflowHttpError(401,'ADMIN_TOKEN_INVALID','denied'))):of({...execution(),status:'PASSED'});
    }
  });
  h.refreshTicks.next(1);await tick(h.fixture);h.refreshTicks.next(2);equal(calls,1,'no automatic retry after refusal');assert(h.text().includes('ADMIN_TOKEN_INVALID'),'actual code visible');
  h.fixture.componentInstance.refresh();await tick(h.fixture);equal(calls,2,'explicit manual refresh');assert(h.text().includes('PASSED'),'manual status received');h.fixture.destroy();
});
test('tracking cancels on project change and ignores stale in-flight responses',async()=>{
  const pending=new Subject<VersionedRobotExecution>();let calls=0;
  const h=await mount(ExecutionDetailComponent,{get:()=>of(execution()),reports:()=>of([]),refresh:()=>{calls++;return pending;}});
  h.refreshTicks.next(1);h.refreshTicks.next(2);equal(calls,1,'no overlapping refresh requests');h.context.project$.next({...project,id:'other'});
  pending.next({...execution(),status:'PASSED'});pending.complete();h.refreshTicks.next(3);await tick(h.fixture);
  equal(calls,1,'old subscription cancelled');assert(!h.text().includes('PASSED'),'stale response not rendered');h.fixture.destroy();
});
test('incoherent refresh receipt is rejected and bounded tracking preserves the last server state',async()=>{
  const h=await mount(ExecutionDetailComponent,{get:()=>of(execution()),reports:()=>of([]),refresh:()=>of({...execution(),projectId:'other',status:'PASSED'})});
  h.refreshTicks.next(1);await tick(h.fixture);assert(h.text().includes('EXECUTION_REFRESH_CONTEXT_MISMATCH'),'context mismatch disclosed');
  equal(h.fixture.componentInstance.execution?.status,'QUEUED','no foreign transition');h.fixture.destroy();TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] });
  let calls=0;const bounded=await mount(ExecutionDetailComponent,{get:()=>of(execution()),reports:()=>of([]),refresh:()=>{calls++;return of(execution());}});
  for(let i=0;i<160;i++)bounded.refreshTicks.next(i);await tick(bounded.fixture);
  equal(calls,150,'bounded polling');equal(bounded.fixture.componentInstance.execution?.status,'QUEUED','no fabricated terminal status');
  assert(bounded.text().includes('limite'),'manual continuation offered');bounded.fixture.destroy();
});
test('report downloads enforce persisted size and hash before creating a downloadable URL',async()=>{
  const blob=new Blob(['<html>trusted report</html>'],{type:'text/html'});
  const sha256=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',await blob.arrayBuffer()))).map(n=>n.toString(16).padStart(2,'0')).join('');
  const metadata={id:'r',executionId:'execution',reportType:'REPORT_HTML' as const,fileReference:'opaque',sha256,byteSize:blob.size,createdAt:'2026-10-29T12:10:09Z'};
  let downloads=0;const previousCreate=URL.createObjectURL,previousClick=dom.window.HTMLAnchorElement.prototype.click;
  URL.createObjectURL=()=>{downloads++;return 'blob:test';};dom.window.HTMLAnchorElement.prototype.click=function(){};
  try{
    const h=await mount(ExecutionDetailComponent,{get:()=>of({...execution(),status:'PASSED'}),reports:()=>of([metadata]),getReport:()=>of(blob)});
    await h.fixture.componentInstance.download({...metadata,byteSize:blob.size+1},'report.html');equal(downloads,0,'wrong size refused');assert(h.fixture.componentInstance.error.includes('REPORT_SIZE_MISMATCH'),'size diagnostic');
    await h.fixture.componentInstance.download({...metadata,sha256:'0'.repeat(64)},'report.html');equal(downloads,0,'wrong digest refused');
    await h.fixture.componentInstance.download(metadata,'report.html');equal(downloads,1,'verified report downloadable');
    assert(!h.element.querySelector('iframe,script'),'report never rendered as HTML');h.fixture.destroy();
  }finally{URL.createObjectURL=previousCreate;dom.window.HTMLAnchorElement.prototype.click=previousClick;}
});

for (const status of ['PASSED', 'UNKNOWN'] as const) {
  test(`latest ${status} stays distinct from publication with version-scoped history and reports`, async () => {
    let starts = 0;
    const h = await mount(VersionExecutionPanelComponent, { listForScenario: () => of([
      { ...execution('other-version'), scenarioVersionId: 'v2', status: 'PASSED', queuedAt: '2026-10-30T10:00:00Z' },
      { ...execution('latest'), status, queuedAt: '2026-10-29T10:00:00Z' },
      { ...execution('older'), status: 'FAILED' }]), start: () => { starts++; return of(execution()); } });
    equal(h.element.querySelector('.execution-status')?.textContent, status, 'persisted status badge');
    assert(!h.element.querySelector('.latest-version-execution')?.textContent?.includes('other-version'), 'no foreign version result');
    assert(h.element.querySelector('.history-link')?.getAttribute('href')?.includes('versionId=v'), 'version scoped history');
    assert(h.element.querySelector('.latest-version-execution a')?.getAttribute('href')?.includes('/execution-history/latest?'), 'report link uses latest execution');
    equal(starts, 0, 'presentation does not launch Robot'); h.fixture.destroy();
  });
}
test('PASSED diagnostic is preserved without an error label and dates are French', async () => {
  const h = await mount(ExecutionDetailComponent, { get: () => of({ ...execution(), status: 'PASSED', exitCode: 0, errorMessage: 'Diagnostic conservé' }), reports: () => of([]) });
  assert(h.element.querySelector('.runner-diagnostic')?.textContent?.includes('Diagnostic serveur : Diagnostic conservé'), 'diagnostic kept as information');
  assert(!h.text().includes('Erreur :'), 'no successful execution presented as an error');
  assert(h.text().includes('oct. 2026'), 'French date'); h.fixture.destroy();
});

let failures=0;
for(const entry of tests){try{TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] }); await entry.run();console.log(`PASS ${entry.name}`);}catch(error){failures++;console.error(`FAIL ${entry.name}`,error);}finally{TestBed.resetTestingModule(); TestBed.configureTestingModule({ providers: [securityContextFixtureProvider()] });}}
console.log(`D6 : ${tests.length} exécutés, ${tests.length-failures} réussis, ${failures} échoués, 0 ignoré`);
if(failures)throw new Error(`${failures} test(s) D6 en échec`);
