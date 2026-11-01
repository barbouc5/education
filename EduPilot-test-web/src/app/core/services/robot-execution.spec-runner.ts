import '@angular/compiler';

import { HttpErrorResponse } from '@angular/common/http';
import { Observable, Subject, defer, firstValueFrom, of, throwError, toArray } from 'rxjs';

import {
  RobotExecutionResponse,
  RobotExecutionStatus,
  canStartRobotExecution,
  isValidPublishedSuiteName
} from '../models/robot-execution.models';
import { RobotExecutionService, RobotExecutionServiceError } from './robot-execution.service';
import { RobotExecutionTracker } from './robot-execution-tracker.service';
import { TestProjectService, normalizeProjectPayload } from './test-project.service';

type Test = { name: string; run: () => void | Promise<void> };
const tests: Test[] = [];

function test(name: string, run: Test['run']): void { tests.push({ name, run }); }
function assert(condition: unknown, message: string): asserts condition {
  if (!condition) throw new Error(message);
}
function equal<T>(actual: T, expected: T, message: string): void {
  assert(Object.is(actual, expected), `${message}: attendu ${String(expected)}, obtenu ${String(actual)}`);
}
function wait(milliseconds: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, milliseconds));
}

function execution(status: RobotExecutionStatus): RobotExecutionResponse {
  return {
    id: '0da73bf1-714b-4dc5-8bbb-1845c5ce62ce',
    suite: 'scenario.robot',
    status,
    queuedAt: '2026-10-13T18:22:33Z',
    startedAt: status === 'QUEUED' ? null : '2026-10-13T18:22:34Z',
    finishedAt: ['QUEUED', 'RUNNING'].includes(status) ? null : '2026-10-13T18:22:36Z',
    exitCode: status === 'PASSED' ? 0 : null,
    message: status
  };
}

class FakeHttpClient {
  postResult = of(execution('QUEUED'));
  getResult: Observable<RobotExecutionResponse | Blob> = of(execution('PASSED'));
  lastMethod = '';
  lastUrl = '';
  lastBody: unknown;
  lastOptions: unknown;

  post<T>(url: string, body: unknown, options?: unknown) {
    this.lastMethod = 'POST'; this.lastUrl = url; this.lastBody = body; this.lastOptions = options;
    return this.postResult as unknown as import('rxjs').Observable<T>;
  }

  get<T>(url: string, options?: unknown) {
    this.lastMethod = 'GET'; this.lastUrl = url; this.lastOptions = options;
    return this.getResult as unknown as import('rxjs').Observable<T>;
  }
}

test('génération publiée active un nom de suite sûr', () => {
  assert(isValidPublishedSuiteName('afficher-les-eleves.robot'), 'nom publié refusé');
  assert(canStartRobotExecution(true, 'afficher-les-eleves.robot', false, false), 'bouton désactivé');
});

test('génération non publiée ou nom invalide désactive l’exécution', () => {
  assert(!canStartRobotExecution(false, 'scenario.robot', false, false), 'non publié accepté');
  assert(!canStartRobotExecution(true, '../scenario.robot', false, false), 'traversée acceptée');
  assert(!canStartRobotExecution(true, undefined, false, false), 'absence de suite acceptée');
});

test('démarrage en cours et polling préviennent les doubles clics', () => {
  assert(!canStartRobotExecution(true, 'scenario.robot', true, false), 'double clic pendant POST');
  assert(!canStartRobotExecution(true, 'scenario.robot', false, true), 'double clic pendant polling');
});

test('payload projet normalise les espaces sans ajouter de configuration Robot', () => {
  const payload = normalizeProjectPayload({
    technicalKey: ' application-a ', name: ' Application A ', description: ' ',
    applicationType: ' WEB ', active: true, projectRevision: 1
  });
  equal(payload.technicalKey, 'application-a', 'identifiant technique non normalisé');
  equal(payload.name, 'Application A', 'nom non normalisé');
  equal(payload.description, null, 'description vide non normalisée');
  equal(payload.applicationType, 'WEB', 'type non normalisé');
  assert(!('robotConfigured' in payload), 'configuration Robot ajoutée au payload de création');
});

test('payload administratif exclut la configuration Robot même depuis un projet complet', () => {
  const payload = normalizeProjectPayload({ technicalKey: 'demo', name: 'Demo', description: null,
    applicationType: 'WEB', active: true, projectRevision: 9, configurationVersion: 4,
    robotConfigured: true, id: 'p' } as Parameters<typeof normalizeProjectPayload>[0]);
  equal(payload.projectRevision, 9, 'révision administrative');
  assert(!('configurationVersion' in payload), 'version catalogue envoyée');
  assert(!('robotConfigured' in payload), 'configuration Robot envoyée');
  assert(!('id' in payload), 'identité envoyée dans le corps');
});

test('PUT projet conserve la révision et transmet le conflit sans répétition automatique', async () => {
  let calls = 0;
  let body: unknown;
  const http = { put: (_url: string, value: unknown) => {
    calls++; body = value;
    return throwError(() => new HttpErrorResponse({ status: 409, error: { code: 'PROJECT_REVISION_CONFLICT' } }));
  } };
  const service = new TestProjectService(http as never);
  Object.defineProperty(service, 'getAdminToken', { value: () => 'fixture-admin-token' });
  let failure: HttpErrorResponse | undefined;
  try {
    await firstValueFrom(service.updateProject('p', { technicalKey: 'demo', name: 'Demo', description: null,
      applicationType: 'WEB', active: true, projectRevision: 9 }));
  } catch (error) { failure = error as HttpErrorResponse; }
  equal(calls, 1, 'répétition implicite');
  equal((body as {projectRevision: number}).projectRevision, 9, 'révision envoyée');
  equal(failure?.status, 409, 'statut masqué');
  equal(failure?.error.code, 'PROJECT_REVISION_CONFLICT', 'code masqué');
});

test('POST démarre l’exécution via EduPilot-ai sans jeton Runner', async () => {
  const http = new FakeHttpClient();
  const service = new RobotExecutionService(http as never);
  const response = await firstValueFrom(service.startExecution('scenario.robot'));
  equal(response.status, 'QUEUED', 'statut initial');
  equal(http.lastUrl, '/api/robot-executions', 'URL du POST');
  equal((http.lastBody as { suite: string }).suite, 'scenario.robot', 'suite transmise');
  equal(http.lastOptions, undefined, 'options inattendues pouvant contenir un jeton');
});

test('polling suit QUEUED puis RUNNING puis PASSED et s’arrête', async () => {
  const statuses: RobotExecutionStatus[] = ['QUEUED', 'RUNNING', 'PASSED'];
  let calls = 0;
  const service = { getExecution: () => defer(() => of(execution(statuses[calls++]))) };
  const tracker = new RobotExecutionTracker(service as unknown as RobotExecutionService);
  const received = await firstValueFrom(tracker.track('id', new Subject<void>(), 1).pipe(toArray()));
  equal(received.map((item) => item.status).join(','), 'QUEUED,RUNNING,PASSED', 'transitions');
  equal(calls, 3, 'polling non arrêté au statut terminal');
});

for (const terminal of ['FAILED', 'ERROR', 'TIMED_OUT'] as RobotExecutionStatus[]) {
  test(`polling s’arrête sur ${terminal}`, async () => {
    let calls = 0;
    const service = { getExecution: () => { calls++; return of(execution(terminal)); } };
    const tracker = new RobotExecutionTracker(service as unknown as RobotExecutionService);
    const received = await firstValueFrom(tracker.track('id', new Subject<void>(), 1).pipe(toArray()));
    equal(received[0].status, terminal, 'statut terminal perdu');
    equal(calls, 1, 'requête supplémentaire après statut terminal');
  });
}

test('signal de destruction annule le polling', async () => {
  let calls = 0;
  const stop$ = new Subject<void>();
  const service = { getExecution: () => { calls++; return of(execution('RUNNING')); } };
  const tracker = new RobotExecutionTracker(service as unknown as RobotExecutionService);
  const subscription = tracker.track('id', stop$, 1).subscribe();
  await wait(5);
  stop$.next();
  const callsAtDestruction = calls;
  await wait(5);
  equal(calls, callsAtDestruction, 'polling actif après destruction');
  assert(subscription.closed, 'abonnement non libéré');
});

test('erreurs HTTP 400, 404, 502 et 504 sont traduites', async () => {
  const expected = new Map([[400, 'invalid-request'], [404, 'not-found'], [502, 'runner-unavailable'], [504, 'timeout']]);
  for (const [status, kind] of expected) {
    const http = new FakeHttpClient();
    http.postResult = throwError(() => new HttpErrorResponse({ status, error: { code: 'PRIVATE', message: 'secret' } }));
    const service = new RobotExecutionService(http as never);
    try {
      await firstValueFrom(service.startExecution('scenario.robot'));
      throw new Error(`HTTP ${status} non rejeté`);
    } catch (error) {
      assert(error instanceof RobotExecutionServiceError, `erreur ${status} non typée`);
      equal(error.kind, kind, `mapping HTTP ${status}`);
      assert(!error.message.includes('secret'), 'détail sensible exposé');
    }
  }
});

test('erreur réseau est distinguée', async () => {
  const http = new FakeHttpClient();
  http.postResult = throwError(() => new HttpErrorResponse({ status: 0 }));
  const service = new RobotExecutionService(http as never);
  try {
    await firstValueFrom(service.startExecution('scenario.robot'));
    throw new Error('erreur réseau non rejetée');
  } catch (error) {
    assert(error instanceof RobotExecutionServiceError, 'erreur réseau non typée');
    equal(error.kind, 'network', 'catégorie réseau');
  }
});

test('rapport HTML est récupéré comme Blob via EduPilot-ai', async () => {
  const http = new FakeHttpClient();
  const blob = new Blob(['<html>rapport</html>'], { type: 'text/html' });
  http.getResult = of(blob);
  const service = new RobotExecutionService(http as never);
  const result = await firstValueFrom(service.getReport('execution-id', 'report.html'));
  equal(result, blob, 'Blob du rapport');
  equal(http.lastUrl, '/api/robot-executions/execution-id/reports/report.html', 'URL du rapport');
  equal((http.lastOptions as { responseType: string }).responseType, 'blob', 'type de réponse');
});

test('URL same-origin du rapport conserve son contexte HTTP', () => {
  const service = new RobotExecutionService(new FakeHttpClient() as never);
  equal(
    service.reportUrl('execution/id', 'log.html'),
    '/api/robot-executions/execution%2Fid/reports/log.html',
    'URL directe du journal'
  );
});

let failures = 0;
for (const current of tests) {
  try {
    await current.run();
    console.log(`PASS ${current.name}`);
  } catch (error) {
    failures++;
    console.error(`FAIL ${current.name}`, error);
  }
}
if (failures > 0) throw new Error(`${failures} test(s) en échec`);
console.log(`${tests.length} tests réussis`);
