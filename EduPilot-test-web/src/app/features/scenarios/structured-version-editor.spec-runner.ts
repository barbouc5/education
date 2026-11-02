import 'zone.js/node';
import '@angular/compiler';
import { JSDOM } from 'jsdom';
import { TestBed } from '@angular/core/testing';
import { BrowserDynamicTestingModule, platformBrowserDynamicTesting } from '@angular/platform-browser-dynamic/testing';
import { HttpClient, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { StructuredVersionEditorComponent } from './structured-version-editor.component';
import { SecurityContextService } from '../../core/services/security-context.service';
import { RobotScenarioWorkflowApiService, StructuredVersionView } from '../../core/services/robot-scenario-workflow-api.service';

const dom = new JSDOM('<!doctype html><html><body></body></html>', { url: 'http://edupilot.test/' });
dom.window.confirm = () => true;
for (const name of ['window', 'document', 'navigator', 'Node', 'Element', 'HTMLElement', 'Event', 'HTMLInputElement'] as const)
  Object.defineProperty(globalThis, name, { configurable: true, value: dom.window[name] });
TestBed.initTestEnvironment(BrowserDynamicTestingModule, platformBrowserDynamicTesting());
const tests: { name: string; run: () => void | Promise<void> }[] = [];
function test(name: string, run: () => void | Promise<void>) { tests.push({name, run}); }
function assert(value: unknown, message: string): asserts value { if (!value) throw new Error(message); }
const url = '/api/test-projects/p/scenarios/s/versions/v';
function view(status = 'DRAFT'): StructuredVersionView {
  return {projectId: 'p', scenarioId: 's', versionId: 'v', versionNumber: 2, status, editToken: 'a'.repeat(64),
    sourceVersionId: 'v1', origin: 'DERIVED_STRUCTURED', businessDescription: 'Vérifier le titre',
    plan: {schemaVersion: '1.0', name: 'Afficher les élèves', steps: [
      {keyword: 'Aller a la page EduPilot', arguments: ['/eleves']}, {keyword: 'Verifier le titre de page', arguments: ['élèves']} ]}};
}
function setup(status = 'DRAFT', allowed = true) {
  const security = {ensure: () => {}, can: (_action: string, project: string) => allowed && project === 'p'};
  TestBed.configureTestingModule({providers: [provideHttpClient(), provideHttpClientTesting(), {provide: RobotScenarioWorkflowApiService, useFactory: (http: HttpClient) => new RobotScenarioWorkflowApiService(http), deps: [HttpClient]}, {provide: SecurityContextService, useValue: security}]});
  const fixture = TestBed.createComponent(StructuredVersionEditorComponent);
  for (const [key,value] of Object.entries({projectId: 'p',scenarioId: 's',versionId: 'v',status})) fixture.componentRef.setInput(key,value);
  fixture.detectChanges();
  const backend = TestBed.inject(HttpTestingController);
  return {fixture, component: fixture.componentInstance, backend};
}
test('published version offers derivation without exposing mutable fields or a technical token', () => {
  const h=setup('PUBLISHED'); let receipt: any; h.component.versionCreated.subscribe(v=>receipt=v);
  assert(h.fixture.nativeElement.textContent.includes('Créer une nouvelle version'), 'derive visible');
  assert(!h.fixture.nativeElement.querySelector('input'), 'V1 immutable');
  h.component.derive(); h.backend.expectOne(url+'/structured-edit').flush(view('PUBLISHED'));
  const req=h.backend.expectOne(url+'/derive'); assert(req.request.method==='POST','POST');
  assert(!req.request.headers.has('X-EduPilot-Admin-Token') && req.request.body.plan===undefined,'no token or client plan');
  req.flush({scenarioId:'s',versionId:'v2',versionNumber:2,publicationStatus:'DRAFT'});
  assert(receipt.versionId==='v2','open new draft receipt'); h.fixture.destroy(); h.backend.verify();
});
test('DRAFT editor displays source and existing arguments, preserves literal pipe on save', () => {
  const h=setup(); let saved=0; h.component.saved.subscribe(()=>saved++);
  h.component.open(); h.backend.expectOne(url+'/structured-edit').flush(view()); h.fixture.detectChanges();
  assert(h.fixture.nativeElement.textContent.includes('v1'),'source shown');
  const input=h.fixture.nativeElement.querySelector('[aria-label="Étape 2 argument 1"]') as HTMLInputElement;
  input.value='Eleves | Scholar MBA'; input.dispatchEvent(new dom.window.Event('input')); h.fixture.detectChanges();
  h.component.save(); const req=h.backend.expectOne(url+'/structured-edit');
  assert(req.request.method==='PUT','PUT'); assert(req.request.body.plan.steps[1].arguments[0]==='Eleves | Scholar MBA','literal title');
  assert(req.request.body.plan.steps[0].arguments[0]==='/eleves','route unchanged');
  assert(!req.request.headers.has('X-EduPilot-Admin-Token'),'no secret');
  req.flush({...view(),editToken:'b'.repeat(64),plan:req.request.body.plan}); assert(saved===1,'saved only on success');
  h.fixture.destroy(); h.backend.verify();
});
test('no permission hides actions and blocks imperative calls', () => {
  const h=setup('DRAFT',false); h.component.open(); h.component.save(); h.component.derive();
  assert(!h.fixture.nativeElement.querySelector('button'),'no actions'); h.backend.expectNone(url+'/structured-edit'); h.fixture.destroy(); h.backend.verify();
});
for (const status of [401,403,409]) test(`HTTP ${status} preserves refusal and emits no success`, async () => {
  const h=setup(); let saved=0; h.component.saved.subscribe(()=>saved++); h.component.open(); h.backend.expectOne(url+'/structured-edit').flush(view());
  h.component.save(); h.backend.expectOne(url+'/structured-edit').flush({code:'SERVER_REFUSAL',message:'Refused'},{status,statusText:'Refused'});
  await new Promise(resolve=>setTimeout(resolve,0));
  assert(saved===0 && h.component.message.includes(String(status)) && h.component.message.includes('SERVER_REFUSAL'),'explicit error');
  h.fixture.destroy(); h.backend.verify();
});
test('changing project cancels editor reads and clears old plan', () => {
  const h=setup(); h.component.open(); const req=h.backend.expectOne(url+'/structured-edit');
  h.fixture.componentRef.setInput('projectId','other'); h.fixture.detectChanges();
  assert(req.cancelled && !h.component.plan && !h.component.view,'stale scope discarded'); h.fixture.destroy(); h.backend.verify();
});
test('mismatched scope cannot initialize an editor', () => {
  const h=setup(); h.component.open(); h.backend.expectOne(url+'/structured-edit').flush({...view(),projectId:'foreign'});
  assert(!h.component.plan && !!h.component.message,'fail closed'); h.fixture.destroy(); h.backend.verify();
});
test('ambiguous derive retry reuses idempotency key', async () => {
  const h=setup('PUBLISHED'); h.component.derive(); h.backend.expectOne(url+'/structured-edit').flush(view('PUBLISHED'));
  const first=h.backend.expectOne(url+'/derive'); const key=first.request.body.idempotencyKey;
  first.flush({code:'UNAVAILABLE'},{status:503,statusText:'Unavailable'}); await new Promise(resolve=>setTimeout(resolve,0));
  h.component.derive(); h.backend.expectOne(url+'/structured-edit').flush(view('PUBLISHED')); const retry=h.backend.expectOne(url+'/derive');
  assert(retry.request.body.idempotencyKey===key,'no duplicate version on retry'); retry.flush({scenarioId:'s',versionId:'v2',versionNumber:2,publicationStatus:'DRAFT'});
  h.fixture.destroy(); h.backend.verify();
});

function work() {
  return {projectId:'p',scenarioId:'s',versionId:'v',revision:1,editToken:'c'.repeat(64),compiled:false,
    document:{name:'Afficher les élèves',description:'Ouvrir la page des élèves et vérifier le titre',steps:[
      {id:'one',description:'Ouvrir la page élèves',keywordId:'nav',arguments:['/eleves'],origin:'MANUAL',state:'VALIDATED',businessConfirmed:true},
      {id:'two',description:'Vérifier le titre',keywordId:null,arguments:[],origin:'AI',state:'UNRESOLVED'}]},
    catalog:{projectId:'p',configurationVersion:5,keywords:[
      {id:'nav',resourceId:'r1',name:'Aller a la page EduPilot',normalizedName:'aller a la page edupilot',businessDescription:null,displayOrder:1,
        arguments:[{id:'a1',position:0,name:'route',type:'ROUTE',maxLength:120,required:true,allowedValues:['/eleves','/cours']}]},
      {id:'title',resourceId:'r1',name:'Verifier le titre de page',normalizedName:'verifier le titre de page',businessDescription:null,displayOrder:2,
        arguments:[{id:'a2',position:0,name:'expectedTitle',type:'TEXT',maxLength:120,required:true,allowedValues:[]}]}
    ]}};
}
function openWork(h: ReturnType<typeof setup>) {
  h.component.openAssistant('steps');h.backend.expectOne(url+'/finalization').flush(work());h.fixture.detectChanges();
}
test('assistant resumes a DRAFT with project catalogue signatures and incomplete steps', () => {
  const h=setup();openWork(h);
  const assistant=h.fixture.nativeElement.querySelector('section[aria-label="Assistant de finalisation des scénarios IA"]') as HTMLElement | null;
  assert(!!assistant && assistant.textContent?.includes('Finaliser le scénario'),'assistant section and user-facing heading visible');
  assert(h.fixture.nativeElement.querySelectorAll('select').length===2,'one V4 selection per step');
  assert(h.component.validatedCount===1,'partial completeness');
  assert(h.component.businessConfirmedCount===1 && h.component.associatedCount===1 && h.component.validatedCount===1
    && h.component.correctionCount===1,'old JSON without businessConfirmed is unconfirmed and counters are separate');
  assert(!h.fixture.nativeElement.textContent.includes('Proposition IA disponible'),'comparison hidden without a pending proposal');
  assert(!h.fixture.nativeElement.textContent.includes('jeton administrateur'),'no token prompt');
  h.fixture.destroy();h.backend.verify();
});
test('French and deterministic modes retain unsaved document and manual corrections', () => {
  const h=setup();openWork(h);h.component.document!.description='Une nouvelle description française';h.component.descriptionChanged();
  h.component.openAssistant('french');h.component.openAssistant('steps');
  assert(h.component.document!.description==='Une nouvelle description française' && h.component.dirty,'unsaved text retained');
  h.component.propose('ALL');h.backend.expectNone(url+'/finalization/proposals');
  h.fixture.destroy();h.backend.verify();
});
test('selecting keywords saves exact values and backend returns automatic technical validation', () => {
  const h=setup();openWork(h);const step=h.component.document!.steps[1];
  h.component.selectKeyword(step,'title');h.fixture.detectChanges();
  assert(step.arguments.length===1 && step.state==='UNRESOLVED','signature initialised');
  assert(!!h.fixture.nativeElement.querySelector('[aria-label="Étape 2 paramètre expectedTitle"]'),'signature label');
  step.arguments[0]='Eleves | Scholar MBA';h.component.changed(step,'binding');
  assert(h.component.associatedCount===2 && h.component.validatedCount===1 && h.component.businessConfirmedCount===1
    && !h.component.readyForCompilation,'technical validation does not imply business confirmation');
  h.component.confirmBusiness(step,true);
  assert(!h.component.readyForCompilation && h.component.technicalStatus(step).includes('enregistrer'),'backend validates the binding on save');
  h.component.saveWork();const req=h.backend.expectOne(url+'/finalization');
  assert(req.request.method==='PUT' && req.request.body.document.steps[1].arguments[0]==='Eleves | Scholar MBA','literal pipe');
  assert(req.request.body.document.steps[1].businessConfirmed===true,'business confirmation persisted');
  assert(req.request.body.editToken==='c'.repeat(64) && req.request.body.revision===1,'optimistic catalogue/revision token');
  const checkedDocument={...req.request.body.document,steps:req.request.body.document.steps.map((s:any)=>({...s,state:s.keywordId?'VALIDATED':'UNRESOLVED'}))};
  req.flush({...work(),revision:2,document:checkedDocument});
  assert(!h.component.dirty,'saved');
  assert(h.component.readyForCompilation,'server validation and BA confirmation now permit compilation');
  assert(h.component.saveNotice.includes('Brouillon enregistré'),'clear save confirmation');
  assert(h.component.keywordName(h.component.document!.steps[1])==='Verifier le titre de page','saved choice remains resolved in server response');
  h.component.reloadWork();h.backend.expectOne(url+'/finalization').flush({...work(),revision:2,document:checkedDocument});
  assert(h.component.document!.steps[1].keywordId==='title' && h.component.document!.steps[1].arguments[0]==='Eleves | Scholar MBA',
    'association and exact argument survive backend reload');
  h.fixture.destroy();h.backend.verify();
});
test('business intent can be confirmed while Robot association is unresolved', () => {
  const h=setup();openWork(h);const step=h.component.document!.steps[1];
  h.component.confirmBusiness(step,true);
  assert(h.component.businessConfirmedCount===2 && h.component.associatedCount===1 && h.component.correctionCount===1,
    'business confirmation is independent of technical association');
  assert(!h.component.readyForCompilation,'unresolved association blocks compilation');
  h.fixture.destroy();h.backend.verify();
});
test('missing business confirmation does not inflate the technical correction count', () => {
  const h=setup();openWork(h);const step=h.component.document!.steps[1];
  h.component.selectKeyword(step,'title');step.arguments=['cours'];step.state='VALIDATED';
  h.component.confirmBusiness(step,false);
  assert(h.component.correctionCount===0,'technically valid associations do not count as technical corrections');
  assert(h.component.businessConfirmedCount===1,'business confirmation remains a separate count');
  assert(!h.component.readyForCompilation,'business confirmation is still required for compilation');
  h.fixture.destroy();h.backend.verify();
});
test('incomplete draft can always be saved without technical or business validation', () => {
  const h=setup();openWork(h);const unresolved=h.component.document!.steps[1];
  h.component.confirmBusiness(unresolved,true);h.component.saveWork();
  const req=h.backend.expectOne(url+'/finalization');
  assert(req.request.method==='PUT' && req.request.body.document.steps[1].keywordId===null,'incomplete selection is persisted');
  assert(req.request.body.document.steps[1].businessConfirmed===true,'business confirmation is independent');
  req.flush({...work(),revision:2,document:req.request.body.document});
  assert(h.component.saveNotice.includes('Brouillon enregistré'),'success is explicit');
  h.fixture.detectChanges();
  assert(!h.fixture.nativeElement.textContent.includes('Association Robot et paramètres vérifiés'),'manual technical confirmation removed');
  h.fixture.destroy();h.backend.verify();
});
test('editing keyword arguments invalidates technical review but retains unchanged business confirmation', () => {
  const h=setup();openWork(h);const step=h.component.document!.steps[0];
  h.component.confirmBusiness(step,true);step.arguments[0]='/cours';h.component.changed(step,'binding');
  assert(step.businessConfirmed && step.state==='UNRESOLVED','meaning retained, technical review invalidated');
  assert(!h.component.readyForCompilation,'modified binding requires BA technical re-review');
  h.fixture.destroy();h.backend.verify();
});
test('steps can be added removed and reordered without duplicating their state', () => {
  const h=setup();openWork(h);const first=h.component.document!.steps[0];h.component.addStep();
  assert(h.component.document!.steps.length===3,'added');h.component.moveStep(0,1);
  assert(h.component.document!.steps[1]===first,'same step moved');h.component.removeStep(2);
  assert(Number(h.component.document!.steps.length)===2 && h.component.dirty,'removed');h.fixture.destroy();h.backend.verify();
});
test('targeted AI proposals never replace saved state before explicit acceptance', () => {
  const h=setup();openWork(h);h.component.propose('MISSING');
  const req=h.backend.expectOne(url+'/finalization/proposals');assert(req.request.body.mode==='MISSING','targeted mode');
  const proposed=work().document;proposed.steps[1].arguments=['Proposition'];
  req.flush({id:'proposal',revision:1,document:proposed,mappingStatus:'PARTIAL',questions:['À confirmer']});h.fixture.detectChanges();
  assert(h.component.document!.steps[1].arguments.length===0,'not overwritten');
  assert(h.fixture.nativeElement.textContent.includes('Proposition IA disponible'),'comparison visible only with a proposal');
  assert(h.component.proposalDiffs.length===1 && !h.fixture.nativeElement.textContent.includes('État du mapping'),'only relevant changes are shown');
  h.component.acceptProposal();const accept=h.backend.expectOne(url+'/finalization/accept');
  assert(accept.request.body.proposalId==='proposal','explicit acceptance');
  accept.flush({...work(),revision:2,document:proposed});assert(h.component.document!.steps[1].arguments[0]==='Proposition','accepted');
  h.fixture.destroy();h.backend.verify();
});
test('failed AI proposal preserves saved work and reports technical failure', async () => {
  const h=setup();openWork(h);const before=JSON.stringify(h.component.document);h.component.propose('ALL');
  h.backend.expectOne(url+'/finalization/proposals').flush({code:'AI_SERVICE_UNAVAILABLE',message:'Unavailable'},{status:502,statusText:'Bad Gateway'});
  await new Promise(resolve=>setTimeout(resolve,0));
  assert(JSON.stringify(h.component.document)===before && h.component.message.includes('AI_SERVICE_UNAVAILABLE'),'draft survives');
  h.fixture.destroy();h.backend.verify();
});
test('deterministic compilation calls no AI endpoint and emits only confirmed success', () => {
  const h=setup();h.fixture.componentRef.setInput('provenanceKind','HISTORICAL');h.fixture.detectChanges();
  openWork(h);const step=h.component.document!.steps[1];h.component.selectKeyword(step,'title');step.arguments=['cours'];
  h.component.changed(step,'binding');h.component.confirmBusiness(step,true);
  h.component.saveWork();const save=h.backend.expectOne(url+'/finalization');
  const savedDocument={...save.request.body.document,steps:save.request.body.document.steps.map((s:any)=>({...s,state:s.keywordId?'VALIDATED':'UNRESOLVED'}))};
  save.flush({...work(),revision:2,editToken:'d'.repeat(64),document:savedDocument});
  assert(h.component.readyForCompilation,'server checked the V4 binding before deterministic compile');
  h.component.work!.compiled=true;h.fixture.detectChanges();
  assert(h.fixture.nativeElement.textContent.includes('preuve déterministe est absente'),'missing proof offers recovery explanation');
  let saved=0;h.component.saved.subscribe(()=>saved++);h.component.compileWork();
  const compile=h.backend.expectOne(url+'/finalization/compile');
  assert(compile.request.body.revision===2 && compile.request.body.editToken==='d'.repeat(64),'compile uses server-validated revision');
  compile.flush({...work(),revision:2,compiled:true,document:savedDocument});
  assert(saved===1,'explicit compilation success');h.backend.expectNone(url+'/finalization/proposals');h.fixture.destroy();h.backend.verify();
});
test('incomplete work cannot use missing-provenance recovery', () => {
  const h=setup();h.fixture.componentRef.setInput('provenanceKind','HISTORICAL');h.fixture.detectChanges();
  openWork(h);h.component.work!.compiled=true;
  h.component.compileWork();h.backend.expectNone(url+'/finalization/compile');
  assert(!h.component.readyForCompilation,'technical and business validations remain mandatory');
  h.fixture.destroy();h.backend.verify();
});
test('assistant is unavailable on published versions and without update permission', () => {
  const h=setup('PUBLISHED');h.component.openAssistant('steps');h.backend.expectNone(url+'/finalization');
  h.fixture.destroy();h.backend.verify();
});
test('Finaliser directly opens an empty DRAFT and loads its saved proposal without requiring a Robot source',()=>{
  const h=setup();
  const finalize=[...h.fixture.nativeElement.querySelectorAll('button')].find((button: HTMLButtonElement)=>button.textContent?.trim()==='Finaliser ce brouillon') as HTMLButtonElement | undefined;
  assert(!!finalize,'finalization action is available on a modifiable DRAFT');
  finalize!.dispatchEvent(new dom.window.Event('click',{bubbles:true}));
  const base=work();const pending={id:'proposal-from-preview',revision:base.revision,document:{...base.document,description:'Description proposée différente'},mappingStatus:'SAVED_PROPOSAL',questions:[]};
  h.backend.expectOne(url+'/finalization').flush({...base,document:{...base.document,steps:[]},pendingProposal:pending});h.fixture.detectChanges();
  assert(h.component.document?.steps.length===0,'zero technical steps editable');
  assert(h.component.proposal?.id===pending.id,'persisted proposal available for explicit acceptance');
  h.backend.expectNone(url+'/structured-edit');h.backend.expectNone(url+'/derive');
  const assistant=h.fixture.nativeElement.querySelector('section[aria-label="Assistant de finalisation des scénarios IA"]') as HTMLElement | null;
  assert(!!assistant && assistant.textContent?.includes('Finaliser le scénario'),'click opens assistant for an empty DRAFT');
  h.fixture.destroy();h.backend.verify();
});
let failures=0;
for (const {name,run} of tests) {
  try { await run(); console.log(`PASS ${name}`); } catch(error) { failures++; console.error(`FAIL ${name}`,error); }
  finally { TestBed.resetTestingModule(); }
}
dom.window.close(); console.log(`Versions: ${tests.length-failures} passed, ${failures} failed, 0 skipped`);
if(failures) throw new Error(`${failures} version editor tests failed`);
