import 'zone.js/node';
import '@angular/compiler';
import { JSDOM } from 'jsdom';
import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { BrowserDynamicTestingModule, platformBrowserDynamicTesting } from '@angular/platform-browser-dynamic/testing';
import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { SecurityContextService, SecurityView } from './security-context.service';
import { securityFailureInterceptor } from './security-failure.interceptor';
import { SecurityActionDirective } from '../../shared/ui/security-action.directive';
import { DeleteActionComponent } from '../../shared/ui/delete-action.component';

const dom = new JSDOM('<!doctype html><html><body></body></html>', { url: 'http://edupilot.test/' });
for (const name of ['window', 'document', 'navigator', 'Node', 'Element', 'HTMLElement', 'Event', 'MouseEvent'] as const)
  Object.defineProperty(globalThis, name, { configurable: true, value: dom.window[name] });
TestBed.initTestEnvironment(BrowserDynamicTestingModule, platformBrowserDynamicTesting());
const tests: {name: string; run: () => void}[] = [];
function test(name: string, run: () => void) { tests.push({name, run}); }
function assert(value: unknown, message: string): asserts value { if (!value) throw new Error(message); }
function setup() {
  TestBed.configureTestingModule({providers: [provideHttpClient(withInterceptors([securityFailureInterceptor])), provideHttpClientTesting()]});
  return { security: TestBed.inject(SecurityContextService), http: TestBed.inject(HttpClient), backend: TestBed.inject(HttpTestingController) };
}
function view(projectId: string | null, actions: SecurityView['actions'] = []): SecurityView {
  return {userId: 'local-user', authenticationMode: 'LOCAL', projectId, roles: [], permissions: ['PROJECT_ACCESS'], actions, canCreateProject: false};
}
function respond(h: ReturnType<typeof setup>, projectId: string, actions: SecurityView['actions'] = []) {
  const req = h.backend.expectOne(request => request.url === '/api/security/me' && request.params.get('projectId') === (projectId || null));
  assert(req.request.headers.keys().length === 0, 'no technical token or client identity');
  req.flush(view(projectId || null, actions));
}
test('load project context from server without a credential', () => {
  const h = setup(); h.security.selectProject('p'); assert(!h.security.can('SCENARIO_DELETE'), 'deny while loading');
  respond(h, 'p', ['SCENARIO_DELETE']); assert(h.security.can('SCENARIO_DELETE'), 'server capability visible');
  assert(!h.security.can('SCENARIO_PUBLISH'), 'no implicit administrative permission'); h.backend.verify();
});
test('global context has no selected project grant', () => {
  const h = setup(); h.security.selectProject(); respond(h, '');
  assert(!h.security.can('SCENARIO_CREATE'), 'no inferred project'); h.backend.verify();
});
for (const status of [401, 403, 503]) test(`context HTTP ${status} fails closed with a diagnostic`, () => {
  const h = setup(); h.security.selectProject('p');
  h.backend.expectOne('/api/security/me?projectId=p').flush({}, {status, statusText: 'Refused'});
  assert(!h.security.can('SCENARIO_DELETE'), 'denied'); assert(!!h.security.states$.value['p'].error, 'visible diagnostic'); h.backend.verify();
});
test('changing project cancels stale context and removes previous rights immediately', () => {
  const h = setup(); h.security.selectProject('p'); const old = h.backend.expectOne('/api/security/me?projectId=p');
  h.security.selectProject('other'); assert(old.cancelled, 'stale request cancelled');
  respond(h, 'other', ['PROJECT_READ']); assert(!h.security.can('SCENARIO_DELETE'), 'no prior rights');
  assert(!h.security.can('PROJECT_READ', 'p'), 'no previous scope'); h.backend.verify();
});
test('mismatched server project cannot authorize the selected project', () => {
  const h = setup(); h.security.selectProject('p');
  h.backend.expectOne('/api/security/me?projectId=p').flush(view('other', ['SCENARIO_DELETE']));
  assert(!h.security.can('SCENARIO_DELETE'), 'mismatch denied'); h.backend.verify();
});
test('empty security response is an explicit failure, never a successful context', () => {
  const h = setup(); h.security.selectProject('p');
  h.backend.expectOne('/api/security/me?projectId=p').flush(null);
  assert(!h.security.can('SCENARIO_DELETE') && !!h.security.states$.value['p'].error, 'empty body denied with diagnostic'); h.backend.verify();
});
test('malformed project URL never replaces an authorization error with a decoding error', () => {
  const h = setup(); let status = 0;
  h.http.delete('/api/test-projects/%/scenarios/test').subscribe({error: error => status = error.status});
  h.backend.expectOne('/api/test-projects/%/scenarios/test').flush({}, {status: 401, statusText: 'Refused'});
  assert(status === 401, 'original HTTP refusal retained'); h.backend.verify();
});
test('refresh clears old rights until new server response', () => {
  const h = setup(); h.security.selectProject('p'); respond(h, 'p', ['SCENARIO_DELETE']);
  h.security.load(); assert(!h.security.can('SCENARIO_DELETE'), 'pending refresh denied'); respond(h, 'p'); h.backend.verify();
});
for (const status of [401, 403]) test(`operation HTTP ${status} revokes UI hints and keeps original error`, () => {
  const h = setup(); h.security.selectProject('p'); respond(h, 'p', ['SCENARIO_DELETE']); let original = 0;
  h.http.delete('/api/test-projects/p/scenarios/dedicated-test').subscribe({error: e => original = e.status});
  h.backend.expectOne('/api/test-projects/p/scenarios/dedicated-test').flush({}, {status, statusText: 'Refused'});
  assert(original === status && !h.security.can('SCENARIO_DELETE'), 'original refusal preserved, no false success'); h.backend.verify();
});
@Component({standalone: true, imports: [SecurityActionDirective], template: `<button eduPilotAction="SCENARIO_DELETE" [securityProject]="'p'" [disabled]="businessBlocked" (click)="clicks = clicks + 1">Delete</button>`})
class ActionHost { businessBlocked = true; clicks = 0; }
test('action hidden without permission and cannot be clicked; business disabled remains independent', () => {
  const h = setup(); const fixture = TestBed.createComponent(ActionHost); fixture.detectChanges();
  const button = fixture.nativeElement.querySelector('button') as HTMLButtonElement;
  assert(button.style.getPropertyValue('display') === 'none', 'hidden pending'); button.dispatchEvent(new dom.window.MouseEvent('click', {bubbles: true}));
  assert(Number(fixture.componentInstance.clicks) === 0, 'unauthorized click blocked');
  respond(h, 'p', ['SCENARIO_DELETE']); fixture.detectChanges();
  assert(button.style.getPropertyValue('display') !== 'none' && button.disabled, 'authorization does not override lifecycle disabled');
  fixture.componentInstance.businessBlocked = false; fixture.detectChanges(); button.click();
  assert(Number(fixture.componentInstance.clicks) === 1, 'authorized action'); fixture.destroy(); h.backend.verify();
});
test('dedicated DRAFT deletion uses confirmation and no administrative credential', () => {
  const h = setup(); const fixture = TestBed.createComponent(DeleteActionComponent);
  fixture.componentRef.setInput('target', {projectId: 'p', type: 'SCENARIO', itemId: 'dedicated-test-draft'}); fixture.detectChanges();
  respond(h, 'p', ['SCENARIO_DELETE']); let deleted = 0; fixture.componentInstance.deleted.subscribe(() => deleted++);
  fixture.componentInstance.openDialog();
  h.backend.expectOne('/api/test-projects/p/deletion-options?type=SCENARIO&itemId=dedicated-test-draft')
    .flush({name: 'Dedicated test draft', token: 'fresh-server-stamp', allowed: true, blockers: []});
  fixture.componentInstance.confirmation = 'Dedicated test draft'; fixture.componentInstance.submit();
  const req = h.backend.expectOne('/api/test-projects/p/scenarios/dedicated-test-draft');
  assert(req.request.method === 'DELETE' && !req.request.headers.has('X-EduPilot-Admin-Token'), 'server context, no token');
  assert(req.request.body.confirmationName === 'Dedicated test draft' && req.request.body.expectedToken === 'fresh-server-stamp', 'confirmation preserved');
  req.flush(null, {status: 204, statusText: 'No Content'}); assert(deleted === 1, 'only confirmed success emitted'); fixture.destroy(); h.backend.verify();
});
let failures = 0;
for (const {name, run} of tests) {
  try { run(); console.log(`PASS ${name}`); } catch (error) { failures++; console.error(`FAIL ${name}`, error); }
  finally { TestBed.resetTestingModule(); }
}
dom.window.close(); console.log(`Security: ${tests.length - failures} passed, ${failures} failed, 0 skipped`);
if (failures) throw new Error(`${failures} security tests failed`);
