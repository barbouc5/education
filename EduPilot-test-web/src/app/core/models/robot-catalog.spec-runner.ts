// The HTTP service imports Angular injectables. In this standalone Node/esbuild runner
// Angular has no CLI-provided JIT bootstrap, so load the compiler before that graph.
import '@angular/compiler';

import {
  CatalogValidation, ProjectRobotCatalog, catalogMetrics, invalidRoutes, normalizeArguments
} from './robot-catalog.models';
import { firstValueFrom, of } from 'rxjs';
import { ProjectRobotCatalogService } from '../services/project-robot-catalog.service';

type Test = { name: string; run: () => void | Promise<void> };
const tests: Test[] = [];
function test(name: string, run: Test['run']): void { tests.push({ name, run }); }
function assert(condition: unknown, message: string): asserts condition { if (!condition) throw new Error(message); }
function equal<T>(actual: T, expected: T, message: string): void {
  assert(Object.is(actual, expected), `${message}: attendu ${String(expected)}, obtenu ${String(actual)}`);
}

const catalog: ProjectRobotCatalog = {
  projectId: 'project-a', configurationVersion: 7, state: 'ACTIVE', executionState: 'NON_EXECUTABLE',
  robotConfigured: true,
  profile: { catalogVersion: '1.0', testSetupKeyword: 'Ouvrir', testTeardownKeyword: 'Fermer',
    catalogConfigured: true, resourcesConfigured: true, validatedConfigurationVersion: 7,
    validatedAt: '2026-01-01T00:00:00Z', activatedAt: '2026-01-01T00:00:00Z' },
  resources: [{ id: 'resource-a', technicalKey: 'common', displayName: 'common.robot', relativePath: 'common.robot',
    sha256: null, physicalVerifiedAt: null, registryActive: true, associated: true, associationActive: true, importOrder: 0 }],
  keywords: [{ id: 'keyword-a', resourceId: 'resource-a', name: 'Aller à la page', normalizedName: 'aller a la page',
    businessDescription: 'Navigation', active: true, displayOrder: 0,
    arguments: [{ position: 0, name: 'route', type: 'ROUTE', maxLength: 120, required: true, allowedValues: ['/cours'] }] },
  { id: 'keyword-b', resourceId: 'resource-a', name: 'Vérifier', normalizedName: 'verifier',
    businessDescription: null, active: false, displayOrder: 1, arguments: [] }]
};
const validation: CatalogValidation = { projectId: 'project-a', configurationVersion: 7, valid: true,
  errors: [{ severity: 'ERROR', code: 'PROFILE', path: 'profile', message: 'profil absent' }],
  warnings: [{ severity: 'WARNING', code: 'SHA', path: 'resources[0]', message: 'empreinte non vérifiée' }],
  unverifiedChecks: ['physical-file'] };

test('métriques du catalogue affichent actifs, ressources, arguments et diagnostics', () => {
  const metrics = catalogMetrics(catalog, validation);
  equal(metrics.activeKeywords, 1, 'mots-clés actifs'); equal(metrics.associatedResources, 1, 'ressources associées');
  equal(metrics.arguments, 1, 'arguments'); equal(metrics.errors, 1, 'erreurs'); equal(metrics.warnings, 1, 'avertissements');
});

test('normalisation conserve TEXT et déduplique les routes en réordonnant les positions', () => {
  const result = normalizeArguments([{ position: 8, name: ' route ', type: 'ROUTE', maxLength: 80, required: true,
    allowedValues: [' /cours ', '/cours', '', '/eleves'] }, { position: 2, name: ' valeur ', type: 'TEXT', maxLength: 40,
    required: true, allowedValues: ['/ignore'] }]);
  equal(result[0].position, 0, 'position route'); equal(result[0].allowedValues.join(','), '/cours,/eleves', 'routes');
  equal(result[1].position, 1, 'position text'); equal(result[1].allowedValues.length, 0, 'valeurs TEXT supprimées');
});

test('routes non relatives ou dangereuses sont refusées côté interface', () => {
  const invalid = invalidRoutes([{ position: 0, name: 'route', type: 'ROUTE', maxLength: 50, required: true,
    allowedValues: ['/cours', 'https://host', '/../private', '/bad value'] }]);
  equal(invalid.length, 3, 'nombre de routes invalides');
});

test('un catalogue absent conserve les compteurs à zéro', () => {
  const absent = { ...catalog, state: 'ABSENT' as const, profile: null, resources: [], keywords: [] };
  const metrics = catalogMetrics(absent, { ...validation, errors: [], warnings: [] });
  equal(metrics.activeKeywords, 0, 'actifs absents'); equal(metrics.associatedResources, 0, 'ressources absentes');
});

class FakeHttp {
  method = ''; url = ''; body: unknown; options: unknown;
  get<T>(url: string, options?: unknown) { this.method = 'GET'; this.url = url; this.options = options; return of(catalog as unknown as T); }
  post<T>(url: string, body: unknown, options?: unknown) { this.method = 'POST'; this.url = url; this.body = body; this.options = options; return of({} as T); }
  put<T>(url: string, body: unknown, options?: unknown) { this.method = 'PUT'; this.url = url; this.body = body; this.options = options; return of({} as T); }
  patch<T>(url: string, body: unknown, options?: unknown) { this.method = 'PATCH'; this.url = url; this.body = body; this.options = options; return of({} as T); }
  delete<T>(url: string, options?: unknown) { this.method = 'DELETE'; this.url = url; this.options = options; return of({} as T); }
}

test('consultation n’envoie pas de jeton et encode le projectId', async () => {
  const http = new FakeHttp();
  const service = new ProjectRobotCatalogService(http as never, { getAdminToken: () => 'secret' } as never);
  await firstValueFrom(service.getCatalog('project/a'));
  equal(http.method, 'GET', 'méthode consultation'); equal(http.url, '/api/test-projects/project%2Fa/robot-catalog', 'URL encodée');
  assert(http.options === undefined, 'jeton envoyé à tort sur GET');
});

test('mutation sans jeton conserve version attendue et arguments atomiques', async () => {
  const http = new FakeHttp();
  const service = new ProjectRobotCatalogService(http as never, { getAdminToken: () => 'admin-token' } as never);
  await firstValueFrom(service.createKeyword('project-a', { resourceId: 'resource-a', name: 'Tester', businessDescription: null,
    displayOrder: 0, active: true, arguments: [], expectedConfigurationVersion: 7 }));
  equal(http.method, 'POST', 'méthode création');
  equal((http.body as { expectedConfigurationVersion: number }).expectedConfigurationVersion, 7, 'version transmise');
  const headers = (http.options as { headers: { get(name: string): string | null } }).headers;
  equal(headers?.get('X-EduPilot-Admin-Token') ?? null, null, 'aucun jeton navigateur');
});

test('préparation locale du catalogue est un POST dédié sans jeton administrateur navigateur', async () => {
  const http = new FakeHttp();
  const service = new ProjectRobotCatalogService(http as never, { getAdminToken: () => { throw new Error('token must not be read'); } } as never);
  await firstValueFrom(service.prepareLocalDemo('00000000-0000-0000-0000-000000000001'));
  equal(http.method, 'POST', 'méthode de préparation');
  equal(http.url, '/api/test-projects/00000000-0000-0000-0000-000000000001/robot-catalog/prepare-local', 'route locale exacte');
  equal(http.body, null, 'pas de corps contrôlé par le client');
  assert(http.options === undefined, 'aucun jeton client transmis');
});

test('suppression conserve le corps versionné', async () => {
  const http = new FakeHttp();
  const service = new ProjectRobotCatalogService(http as never, { getAdminToken: () => 'admin-token' } as never);
  await firstValueFrom(service.deleteKeyword('project-a', 'keyword-a', 9));
  equal(http.method, 'DELETE', 'méthode suppression');
  equal(((http.options as { body: { expectedConfigurationVersion: number } }).body.expectedConfigurationVersion), 9, 'version suppression');
});

let failures = 0;
for (const current of tests) {
  try { await current.run(); console.log(`PASS ${current.name}`); }
  catch (error) { failures++; console.error(`FAIL ${current.name}`, error); }
}
if (failures) throw new Error(`${failures} test(s) en échec`);
console.log(`${tests.length} tests réussis`);
