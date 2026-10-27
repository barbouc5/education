import '@angular/compiler';

import { HttpBackend, HttpClient, HttpErrorResponse, HttpEvent, HttpRequest, HttpResponse } from '@angular/common/http';
import { Observable, firstValueFrom, of, throwError } from 'rxjs';

import { RobotPlanAssemblyResult, TestSpecificationResponse } from '../models/robot-specification.models';
import {
  BusinessValidationReceipt, PublicationOperation, RobotPlanPreviewReceipt, ScenarioBusinessReview, SourcePreparationReceipt,
  RobotPlanPreviewAnalysis
} from '../models/robot-scenario-workflow.models';
import { VersionedRobotExecution } from '../models/versioned-robot-execution.models';
import { PersistedRobotScenarioService } from './persisted-robot-scenario.service';
import { RobotExecutionService } from './robot-execution.service';
import { RobotExecutionHistoryService } from './robot-execution-history.service';
import { RobotPlanPreviewApiService, RobotPlanPreviewContractError } from './robot-plan-preview-api.service';
import { RobotScenarioService } from './robot-scenario.service';
import { RobotScenarioWorkflowApiService } from './robot-scenario-workflow-api.service';
import { RobotWorkflowHttpError, RobotPlanPreviewDiagnosticError } from './robot-workflow-http';
import { VersionedRobotExecutionApiService } from './versioned-robot-execution-api.service';

const tests: { name: string; run: () => void | Promise<void> }[] = [];
function test(name: string, run: () => void | Promise<void>): void { tests.push({ name, run }); }
function assert(value: unknown, message: string): asserts value { if (!value) throw new Error(message); }
function equal(actual: unknown, expected: unknown, message: string): void {
  assert(Object.is(actual, expected), `${message}: attendu ${String(expected)}, obtenu ${String(actual)}`);
}

/** Real Angular HttpClient/HttpRequest serialization, with no network backend. */
class RecordingBackend implements HttpBackend {
  readonly requests: HttpRequest<unknown>[] = [];
  response: unknown = {};
  status = 200;
  failure?: unknown;

  handle(request: HttpRequest<unknown>): Observable<HttpEvent<unknown>> {
    this.requests.push(request);
    return this.failure === undefined
      ? of(new HttpResponse({ body: this.response, status: this.status }))
      : throwError(() => this.failure);
  }
}

const allRequests: HttpRequest<unknown>[] = [];
function clients() {
  const backend = new RecordingBackend();
  // Record all requests even in tests which intentionally fail.
  const handle = backend.handle.bind(backend);
  backend.handle = request => { allRequests.push(request); return handle(request); };
  const http = new HttpClient(backend);
  return {
    backend,
    preview: new RobotPlanPreviewApiService(http),
    workflow: new RobotScenarioWorkflowApiService(http),
    executions: new VersionedRobotExecutionApiService(http)
  };
}
type Clients = ReturnType<typeof clients>;
const project = 'project /?#';
const scenario = 'scenario /?#';
const version = 'version /?#';
const executionId = 'execution /?#';
const P = '/api/test-projects/project%20%2F%3F%23';
const S = `${P}/scenarios/scenario%20%2F%3F%23`;
const V = `${S}/versions/version%20%2F%3F%23`;
const E = `${P}/robot-executions/execution%20%2F%3F%23`;
const hash = 'a'.repeat(64);

type Contract = {
  name: string;
  invoke: (c: Clients) => Observable<unknown>;
  method: 'GET' | 'POST';
  url: string;
  body?: unknown;
};
const contracts: Contract[] = [
  { name: 'analyse indépendante', invoke: c => c.preview.analyze(project, { businessRequest: 'Décrire le besoin' }),
    method: 'POST', url: `${P}/test-specifications/analyze`, body: { businessRequest: 'Décrire le besoin' } },
  { name: 'création preview', invoke: c => c.preview.createPreview(project, { businessRequest: 'Décrire le besoin' }),
    method: 'POST', url: `${P}/test-specifications/previews`, body: { businessRequest: 'Décrire le besoin' } },
  { name: 'création DRAFT', invoke: c => c.preview.createDraft(project, { previewId: 'preview-1', businessName: 'Élèves', businessDescription: 'Description' }),
    method: 'POST', url: `${P}/scenarios/from-preview`, body: { previewId: 'preview-1', businessName: 'Élèves', businessDescription: 'Description' } },
  { name: 'liste scénarios', invoke: c => c.workflow.listScenarios(project), method: 'GET', url: `${P}/scenarios` },
  { name: 'lecture scénario', invoke: c => c.workflow.getScenario(project, scenario), method: 'GET', url: S },
  { name: 'liste versions', invoke: c => c.workflow.listVersions(project, scenario), method: 'GET', url: `${S}/versions` },
  { name: 'lecture version', invoke: c => c.workflow.getVersion(project, scenario, version), method: 'GET', url: V },
  { name: 'contenu de revue', invoke: c => c.workflow.getBusinessReview(project, scenario, version), method: 'GET', url: `${V}/business-validation/content` },
  { name: 'validation métier', invoke: c => c.workflow.validateBusiness(project, scenario, version, { expectedContentHash: hash, idempotencyKey: 'validation-key' }),
    method: 'POST', url: `${V}/business-validation`, body: { expectedContentHash: hash, idempotencyKey: 'validation-key' } },
  { name: 'préparation source', invoke: c => c.workflow.prepareSource(project, scenario, version, { validationId: 'validation-1', expectedContentHash: hash }),
    method: 'POST', url: `${V}/robot-source`, body: { validationId: 'validation-1', expectedContentHash: hash } },
  { name: 'publication sans corps', invoke: c => c.workflow.publish(project, scenario, version), method: 'POST', url: `${V}/publish` },
  { name: 'inspection V11', invoke: c => c.workflow.getPublicationOperation(project, scenario, version), method: 'GET', url: `${V}/publication-operation` },
  { name: 'lancement versionné', invoke: c => c.executions.start(project, scenario, version, { environmentId: 'env-1', idempotencyKey: 'start-key' }),
    method: 'POST', url: `${V}/executions`, body: { environmentId: 'env-1', idempotencyKey: 'start-key' } },
  { name: 'rejeu explicite', invoke: c => c.executions.replay(project, executionId, { idempotencyKey: 'replay-key' }),
    method: 'POST', url: `${E}/replay`, body: { idempotencyKey: 'replay-key' } },
  { name: 'lecture persistée exécution', invoke: c => c.executions.get(project, executionId), method: 'GET', url: E },
  { name: 'refresh explicite sans corps', invoke: c => c.executions.refresh(project, executionId), method: 'POST', url: `${E}/refresh` },
  { name: 'historique sans filtres', invoke: c => c.executions.history(project), method: 'GET', url: `${P}/robot-executions` },
  { name: 'exécutions du scénario', invoke: c => c.executions.listForScenario(project, scenario), method: 'GET', url: `${S}/executions` },
  { name: 'métadonnées rapports', invoke: c => c.executions.reports(project, executionId), method: 'GET', url: `${E}/reports` },
  { name: 'comparaison', invoke: c => c.executions.compare(project, 'left /?', 'right /?'), method: 'GET', url: `${P}/robot-executions/compare` }
];

for (const contract of contracts) {
  test(`contrat HTTP : ${contract.name}`, async () => {
    const c = clients();
    await firstValueFrom(contract.invoke(c));
    equal(c.backend.requests.length, 1, 'un seul appel, sans orchestration implicite');
    const request = c.backend.requests[0];
    equal(request.method, contract.method, 'méthode');
    equal(request.url, contract.url, 'URL et encodage de chaque identifiant');
    equal(request.serializeBody(), contract.body === undefined ? null : JSON.stringify(contract.body), 'corps réellement sérialisé');
    equal(request.headers.keys().length, 0, 'aucun jeton par défaut');
  });
}

test('comparaison préserve les deux identifiants et leur ordre', async () => {
  const c = clients(); await firstValueFrom(c.executions.compare(project, 'left /?', 'right /?'));
  equal(c.backend.requests[0].params.get('left'), 'left /?', 'left');
  equal(c.backend.requests[0].params.get('right'), 'right /?', 'right');
});

test('historique sérialise tous les filtres, zéro et UNKNOWN sans champs arbitraires', async () => {
  const c = clients();
  const filters = { scenarioId: 's /?', versionId: 'v', environmentId: 'env', status: 'UNKNOWN' as const,
    from: '2026-10-23T10:00:00Z', to: '2026-10-23T11:00:00Z', page: 0, size: 25, sort: 'queuedAt,desc', secret: 'not-forwarded' };
  await firstValueFrom(c.executions.history(project, filters));
  const params = c.backend.requests[0].params;
  equal(params.keys().length, 9, 'seuls les filtres REST');
  for (const [key, value] of Object.entries(filters)) equal(params.get(key), key === 'secret' ? null : String(value), key);
});

for (const type of ['report.html', 'log.html', 'output.xml'] as const) {
  test(`rapport binaire : ${type}`, async () => {
    const c = clients(); const blob = new Blob(['contenu vérifié']); c.backend.response = blob;
    equal(await firstValueFrom(c.executions.getReport(project, executionId, type)), blob, 'Blob non transformé');
    const request = c.backend.requests[0];
    equal(request.method, 'GET', 'méthode'); equal(request.url, `${E}/reports/${type}`, 'type REST');
    equal(request.responseType, 'blob', 'réponse binaire'); equal(request.serializeBody(), null, 'sans corps');
  });
}

const assembled: RobotPlanAssemblyResult = {
  status: 'ASSEMBLED', projectId: 'p', catalogConfigurationVersion: 7, registryVersion: 'registry', mappingRulesetVersion: 'rules',
  plan: { schemaVersion: '1.0', name: 'Élèves', steps: [{ keyword: 'Ouvrir', arguments: ['/eleves'] }] },
  traces: [{ businessStepIndex: 0, robotStepIndex: 0, capabilityType: 'NAVIGATION', keywordName: 'Ouvrir', ruleId: 'rule', assertionReferences: [] }], diagnostics: []
};
const notAssembled: RobotPlanAssemblyResult = {
  status: 'NOT_ASSEMBLED', projectId: null, catalogConfigurationVersion: 7, registryVersion: 'registry', mappingRulesetVersion: 'rules',
  plan: null, traces: [], diagnostics: [{ code: 'CAPABILITY_MISSING', businessStepIndex: null, assertionReference: null, message: 'Capacité indisponible' }]
};
const analysis: TestSpecificationResponse = {
  projectId: 'p', catalogConfigurationVersion: 7, specification: null, keywordCandidates: [], issues: [], generationAllowed: false,
  understandingStatus: 'INCOMPLETE', mappingStatus: 'BLOCKED', clarificationQuestions: ['Quelle page ?'], mappingRuleIds: [],
  ragEnabled: false, retrievedKnowledgeCount: 0, retrievedKnowledgeIds: [], retrievalDurationMs: 0,
  mappingDiagnosticStatus: 'NOT_EVALUATED', mappingDiagnostics: [{ stepIndex: 0, status: 'NOT_EVALUATED', capability: null, keywordName: null, ruleId: null, message: null }]
};

test('analyse conserve plan absent, compréhension nulle et diagnostics nullables', async () => {
  const c = clients(); c.backend.response = analysis;
  const result = await firstValueFrom(c.preview.analyze('p', { businessRequest: 'Besoin à préciser' }));
  equal(result, analysis, 'réponse non reconstruite'); equal(result.robotPlanAssembly, undefined, 'assemblage omis');
  equal(result.specification, null, 'specification nulle'); equal(result.mappingDiagnostics[0].keywordName, null, 'keyword nul');
});

test('analyse conserve un assemblage explicitement nul sans fabriquer un plan', async () => {
  const c = clients(); c.backend.response = { ...analysis, robotPlanAssembly: null };
  const result = await firstValueFrom(c.preview.analyze('p', { businessRequest: 'Besoin incomplet' }));
  equal(result.robotPlanAssembly, null, 'null préservé'); equal(result.generationAllowed, false, 'pas de permission ajoutée');
});

for (const assembly of [assembled, notAssembled]) {
  test(`analyse préserve la distinction ${assembly.status}`, async () => {
    const c = clients(); c.backend.response = { ...analysis, robotPlanAssembly: assembly };
    const result = await firstValueFrom(c.preview.analyze('p', { businessRequest: 'Analyser seulement' }));
    equal(result.robotPlanAssembly, assembly, 'assemblage intact');
    if (result.robotPlanAssembly?.status === 'NOT_ASSEMBLED') {
      equal(result.robotPlanAssembly.plan, null, 'aucun plan partiel'); equal(result.robotPlanAssembly.traces.length, 0, 'aucune trace exécutable');
    }
  });
}

test('preview conserve identifiant et expiration sans inventer de compréhension détaillée', async () => {
  const c = clients(); const response: RobotPlanPreviewReceipt = { previewId: 'preview-1', expiresAt: '2026-10-23T10:10:00Z', robotPlanAssembly: assembled };
  c.backend.response = response; c.backend.status = 201;
  const result = await firstValueFrom(c.preview.createPreview('p', { businessRequest: 'Créer seulement une preview' }));
  equal(result.previewId, response.previewId, 'previewId'); equal(result.expiresAt, response.expiresAt, 'expiresAt');
  equal(result, response, 'pas de DTO synthétique ni de second appel IA'); equal(c.backend.requests.length, 1, 'un seul POST');
});

const previewAnalysis: RobotPlanPreviewAnalysis = {
  understanding: { intent: 'Consulter les élèves', preconditions: [], steps: [{ action: 'Ouvrir les élèves', data: [], assertion: null }],
    testData: [], assertions: [], ambiguities: [], clarificationQuestions: [], assumptions: [], missingInformation: [] },
  understandingStatus: 'COMPLETE', mappingStatus: 'MAPPED', mappingDiagnosticStatus: 'MAPPED', generationAllowed: true,
  issues: [], clarificationQuestions: [], mappingRuleIds: ['rule'],
  mappingDiagnostics: [{ stepIndex: 0, status: 'MAPPED', capability: { stepIndex: 0, type: 'NAVIGATION', target: 'élèves', arguments: [] },
    keywordName: 'Ouvrir', ruleId: 'rule', message: null }]
};
const coherentReceipt = { previewId: 'preview-unique', expiresAt: '2026-10-23T10:10:00Z', robotPlanAssembly: assembled, analysis: previewAnalysis };
const diagnosticResponse = { code: 'PREVIEW_NOT_ASSEMBLED', message: 'Operation preview/DRAFT refusee',
  analysis: { ...previewAnalysis, generationAllowed: false, understandingStatus: 'INCOMPLETE', mappingStatus: 'BLOCKED',
    issues: [{ code: 'INCOMPLETE', field: null, message: 'Préciser la page', blocking: true }],
    clarificationQuestions: ['Quelle page ?'], mappingRuleIds: [], mappingDiagnosticStatus: 'NOT_EVALUATED',
    mappingDiagnostics: [{ stepIndex: 0, status: 'NOT_EVALUATED', capability: null, keywordName: null, ruleId: null, message: null }] },
  robotPlanAssembly: { ...notAssembled, projectId: 'p' }
};

test('201 enrichi : contrat cohérent transmis sans reconstruction, un seul POST autorisé explicitement', async () => {
  const c = clients(); c.backend.response = coherentReceipt; c.backend.status = 201;
  const call = c.preview.createCoherentPreview('p', { businessRequest: 'Besoin unique' }, { adminToken: 'local-token' });
  equal(c.backend.requests.length, 0, 'client inerte');
  const receipt = await firstValueFrom(call);
  equal(receipt, coherentReceipt, 'réponse intacte'); equal(receipt.analysis, previewAnalysis, 'neuf champs conservés');
  equal(receipt.previewId, 'preview-unique', 'identifiant'); equal(receipt.expiresAt, coherentReceipt.expiresAt, 'expiration');
  equal(c.backend.requests.length, 1, 'aucun analyze, retry ou DRAFT');
  equal(c.backend.requests[0].url, '/api/test-projects/p/test-specifications/previews', 'endpoint existant');
  equal(c.backend.requests[0].method, 'POST', 'POST');
  equal(c.backend.requests[0].serializeBody(), JSON.stringify({ businessRequest: 'Besoin unique' }), 'corps');
  equal(c.backend.requests[0].headers.get('X-EduPilot-Admin-Token'), 'local-token', 'option locale existante');
});

test('client D1 compatible conserve aussi les neuf champs sans exiger le nouveau parcours', async () => {
  const c = clients(); c.backend.response = coherentReceipt;
  equal((await firstValueFrom(c.preview.createPreview('p', { businessRequest: 'Besoin' }))).analysis, previewAnalysis, 'analysis');
});

const malformedReceipts: unknown[] = [null, [], {}, { ...coherentReceipt, analysis: undefined }, { ...coherentReceipt, analysis: null },
  { ...coherentReceipt, previewId: '' }, { ...coherentReceipt, expiresAt: 'invalide' },
  { ...coherentReceipt, robotPlanAssembly: notAssembled }, { ...coherentReceipt, robotPlanAssembly: { ...assembled, projectId: 'other' } },
  { ...coherentReceipt, robotPlanAssembly: { ...assembled, plan: null } },
  { ...coherentReceipt, robotPlanAssembly: { ...assembled, plan: { steps: [] } } },
  { ...coherentReceipt, robotPlanAssembly: { ...assembled, traces: [{}] } },
  { ...coherentReceipt, robotPlanAssembly: { ...assembled, traces: [] } },
  ...['understanding', 'understandingStatus', 'mappingStatus', 'mappingDiagnosticStatus', 'generationAllowed', 'issues',
    'clarificationQuestions', 'mappingRuleIds', 'mappingDiagnostics'].map(key => ({ ...coherentReceipt, analysis: { ...previewAnalysis, [key]: null } })),
  { ...coherentReceipt, analysis: { ...previewAnalysis, generationAllowed: false } },
  { ...coherentReceipt, analysis: { ...previewAnalysis, understanding: { ...previewAnalysis.understanding, steps: [{}] } } },
  { ...coherentReceipt, analysis: { ...previewAnalysis, mappingDiagnostics: [{ ...previewAnalysis.mappingDiagnostics[0], capability: {} }] } },
  { ...coherentReceipt, analysis: { ...previewAnalysis, issues: [{}] } }
];
for (const [i, body] of malformedReceipts.entries()) {
  test(`parcours cohérent refuse réponse ancienne ou mal formée #${i + 1} sans secours`, async () => {
    const c = clients(); c.backend.response = body; c.backend.status = 201;
    let caught: unknown;
    try { await firstValueFrom(c.preview.createCoherentPreview('p', { businessRequest: 'Besoin' })); } catch (error) { caught = error; }
    assert(caught instanceof RobotPlanPreviewContractError, 'erreur de contrat locale explicite');
    equal(c.backend.requests.length, 1, 'aucun retry, analyze ou création DRAFT');
    equal(c.backend.requests[0].url, '/api/test-projects/p/test-specifications/previews', 'preview seulement');
  });
}

for (const format of ['object', 'text', 'blob'] as const) {
  test(`409 diagnostique ${format} préserve compréhension, diagnostics métier et RobotPlan refusé`, async () => {
    const c = clients(); const body = { ...diagnosticResponse, catalogEligibilityStatus: null };
    c.backend.failure = new HttpErrorResponse({ status: 409, error: format === 'object' ? body
      : format === 'text' ? JSON.stringify(body) : new Blob([JSON.stringify(body)], { type: 'application/json' }) });
    const error = await failureOf(c.preview.createCoherentPreview('p', { businessRequest: 'Besoin' }));
    assert(error instanceof RobotPlanPreviewDiagnosticError, 'refus diagnostique typé');
    equal(error.status, 409, 'HTTP'); equal(error.code, body.code, 'code'); equal(error.message, body.message, 'message');
    equal(error.catalogEligibilityStatus, null, 'éligibilité conservée');
    equal(JSON.stringify(error.analysis), JSON.stringify(body.analysis), 'analysis complète');
    equal(JSON.stringify(error.robotPlanAssembly), JSON.stringify(body.robotPlanAssembly), 'diagnostics assemblage complets');
    equal(error.robotPlanAssembly.plan, null, 'aucun plan'); equal(error.robotPlanAssembly.traces.length, 0, 'aucune trace');
    assert(!('previewId' in error) && !('expiresAt' in error), 'aucune preview consommable');
    equal(c.backend.requests.length, 1, 'aucun retry, analyze ou DRAFT implicite');
  });
}

const malformedRefusals = [{ code: 'PREVIEW_NOT_ASSEMBLED', message: 'Refus générique' },
  { ...diagnosticResponse, previewId: null }, { ...diagnosticResponse, expiresAt: null },
  { ...diagnosticResponse, analysis: null }, { ...diagnosticResponse, analysis: { ...previewAnalysis } },
  { ...diagnosticResponse, robotPlanAssembly: { ...notAssembled, plan: assembled.plan } },
  { ...diagnosticResponse, robotPlanAssembly: { ...notAssembled, traces: assembled.traces } },
  { ...diagnosticResponse, robotPlanAssembly: { ...notAssembled, diagnostics: [{}] } },
  { ...diagnosticResponse, analysis: { ...diagnosticResponse.analysis, mappingDiagnostics: [{}] } }
];
for (const [i, body] of malformedRefusals.entries()) {
  test(`409 générique ou incohérent #${i + 1} conserve le contrat générique`, async () => {
    const c = clients(); c.backend.failure = new HttpErrorResponse({ status: 409, error: body });
    const error = await failureOf(c.preview.createCoherentPreview('p', { businessRequest: 'Besoin' }));
    assert(!(error instanceof RobotPlanPreviewDiagnosticError), 'ne pas promouvoir une anomalie en diagnostics fiables');
    equal(error.status, 409, 'HTTP'); equal(error.code, body.code, 'code'); equal(error.message, body.message, 'message');
    equal(c.backend.requests.length, 1, 'aucun secours');
  });
}

test('un payload diagnostique sous 403 conserve son statut de permission', async () => {
  const c = clients(); c.backend.failure = new HttpErrorResponse({ status: 403, error: diagnosticResponse });
  const error = await failureOf(c.preview.createCoherentPreview('p', { businessRequest: 'Besoin' }));
  assert(!(error instanceof RobotPlanPreviewDiagnosticError), 'uniquement un 409 diagnostique'); equal(error.status, 403, '403');
});

test('expiration et consommation conflictuelle restent explicites sans nouvelle preview ni DRAFT', async () => {
  for (const [status, code] of [[410, 'PREVIEW_EXPIRED'], [409, 'PREVIEW_ALREADY_CONSUMED']] as const) {
    const c = clients(); c.backend.failure = new HttpErrorResponse({ status, error: { code, message: code } });
    const error = await failureOf(c.preview.createDraft('p', { previewId: 'stable-preview', businessName: 'Nom', businessDescription: 'Description' }));
    equal(error.status, status, 'status'); equal(error.code, code, 'code'); equal(c.backend.requests.length, 1, 'aucun retry');
    equal(c.backend.requests[0].url, '/api/test-projects/p/scenarios/from-preview', 'pas de preview de secours');
  }
});

test('DRAFT ne transmet jamais plan, source ou identité, même depuis un objet plus large', async () => {
  const c = clients(); const request = { previewId: 'preview-1', businessName: ' Nom ', businessDescription: ' Description ',
    robotPlan: assembled.plan, robotSource: 'interdit', actorId: 'interdit', permissions: ['PUBLISH_SCENARIO'] };
  c.backend.response = { scenarioId: 's-created', versionId: 'v-created', versionNumber: 1, publicationStatus: 'DRAFT' };
  const result = await firstValueFrom(c.preview.createDraft('p', request));
  equal(c.backend.requests[0].serializeBody(), JSON.stringify({ previewId: 'preview-1', businessName: ' Nom ', businessDescription: ' Description ' }), 'corps allowlisté sans normalisation');
  equal(result.scenarioId, 's-created', 'scenarioId'); equal(result.versionId, 'v-created', 'versionId');
  equal(result.publicationStatus, 'DRAFT', 'pas de publication implicite');
});

test('analyse et preview ne transmettent que businessRequest', async () => {
  const c = clients(); const request = { businessRequest: 'Élèves / cours', plan: assembled.plan, source: 'interdit', actor: 'interdit' };
  await firstValueFrom(c.preview.analyze('p', request)); await firstValueFrom(c.preview.createPreview('p', request));
  for (const call of c.backend.requests) equal(call.serializeBody(), JSON.stringify({ businessRequest: request.businessRequest }), 'corps limité');
});

test('validation, préparation, lancement et rejeu préservent clés et excluent les champs supplémentaires', async () => {
  const c = clients(); const key = ' Clé-idempotente-É /? ';
  await firstValueFrom(c.workflow.validateBusiness('p', 's', 'v', { expectedContentHash: hash, idempotencyKey: key, source: 'interdit' } as { expectedContentHash: string; idempotencyKey: string }));
  await firstValueFrom(c.workflow.prepareSource('p', 's', 'v', { validationId: 'validation-exacte', expectedContentHash: hash, plan: 'interdit' } as { validationId: string; expectedContentHash: string }));
  await firstValueFrom(c.executions.start('p', 's', 'v', { environmentId: 'env-exact', idempotencyKey: key, suite: 'interdit' } as { environmentId: string; idempotencyKey: string }));
  await firstValueFrom(c.executions.replay('p', 'e', { idempotencyKey: key, suite: 'interdit' } as { idempotencyKey: string }));
  const expected = [{ expectedContentHash: hash, idempotencyKey: key }, { validationId: 'validation-exacte', expectedContentHash: hash },
    { environmentId: 'env-exact', idempotencyKey: key }, { idempotencyKey: key }];
  c.backend.requests.forEach((call, i) => equal(call.serializeBody(), JSON.stringify(expected[i]), 'clé et corps conservés'));
});

test('lecture version conserve toutes les sources et dates nullables', async () => {
  const c = clients(); c.backend.response = { id: 'v', scenarioId: 's', projectId: 'p', versionNumber: 1, businessDescription: 'Description',
    robotPlanJson: JSON.stringify(assembled.plan), robotSource: null, robotSourceSha256: null, catalogConfigurationVersion: 7,
    publicationStatus: 'DRAFT', publishedSuiteReference: null, publishedAt: null, createdAt: '2026-10-23T10:00:00Z' };
  const result = await firstValueFrom(c.workflow.getVersion('p', 's', 'v'));
  equal(result.robotSource, null, 'source'); equal(result.robotSourceSha256, null, 'hash');
  equal(result.publishedSuiteReference, null, 'référence'); equal(result.publishedAt, null, 'date');
});

test('validation restitue son audit exact, ses identifiants et la clé serveur', async () => {
  const c = clients(); const response: BusinessValidationReceipt = { id: 'validation-id', projectId: 'p', scenarioId: 's', versionId: 'v',
    contentHash: hash, actor: { id: 'actor', origin: 'SIMULATED' }, idempotencyKey: 'stable-key', requestHash: 'b'.repeat(64), validatedAt: '2026-10-23T10:00:00Z' };
  c.backend.response = response;
  const result = await firstValueFrom(c.workflow.validateBusiness('p', 's', 'v', { expectedContentHash: hash, idempotencyKey: 'stable-key' }));
  equal(result, response, 'audit non reconstruit'); equal(result.id, 'validation-id', 'validationId'); equal(result.idempotencyKey, 'stable-key', 'clé');
});

test('préparation restitue les empreintes, la taille UTF-8 et son lien de validation', async () => {
  const c = clients(); const response: SourcePreparationReceipt = { projectId: 'p', scenarioId: 's', versionId: 'v', validationId: 'validation-id',
    contentHash: hash, actor: { id: 'actor', origin: 'AUTHENTICATED' }, requestHash: hash, sourceSha256: 'b'.repeat(64), sourceBytes: 123,
    generatorVersion: 'server-generator', certificationHash: 'c'.repeat(64), preparedAt: '2026-10-23T10:00:00Z' };
  c.backend.response = response;
  equal(await firstValueFrom(c.workflow.prepareSource('p', 's', 'v', { validationId: 'validation-id', expectedContentHash: hash })), response, 'audit exact');
  equal(c.backend.requests.length, 1, 'aucune publication implicite');
});

test('publication retourne la version serveur sans inspection ou lancement implicite', async () => {
  const c = clients(); c.backend.response = { id: 'v', scenarioId: 's', projectId: 'p', versionNumber: 1, businessDescription: 'Description',
    robotPlanJson: JSON.stringify(assembled.plan), robotSource: 'Source émise par le serveur', robotSourceSha256: hash, catalogConfigurationVersion: 7,
    publicationStatus: 'PUBLISHED', publishedSuiteReference: 'opaque.robot', publishedAt: '2026-10-23T10:00:00Z', createdAt: '2026-10-23T09:00:00Z' };
  const result = await firstValueFrom(c.workflow.publish('p', 's', 'v'));
  equal(result, c.backend.response, 'version exacte'); equal(c.backend.requests.length, 1, 'un POST uniquement');
  equal(c.backend.requests[0].body, null, 'body Angular nul'); equal(c.backend.requests[0].serializeBody(), null, 'aucun octet de corps JSON');
});

test('revue conserve provenance et contentHash serveur sans certification côté client', async () => {
  const c = clients(); const actor = { id: 'actor', origin: 'SIMULATED' as const };
  const response: ScenarioBusinessReview = { projectId: 'p', scenarioId: 's', versionId: 'v', businessName: 'Nom', businessDescription: 'Description',
    plan: assembled.plan!, contentHash: hash, provenance: { schemaVersion: 1, id: 'preview', projectId: 'p', actor,
      createdAt: '2026-10-23T10:00:00Z', expiresAt: '2026-10-23T10:10:00Z', businessRequest: 'Besoin',
      understanding: { intent: 'Intent', preconditions: [], steps: [], testData: [], assertions: [], ambiguities: [], clarificationQuestions: [], assumptions: [], missingInformation: [] },
      validation: { status: 'COMPLETE', issues: [], clarificationQuestions: [] }, assembly: assembled, catalogHash: hash, certificationHash: hash } };
  c.backend.response = response;
  const result = await firstValueFrom(c.workflow.getBusinessReview('p', 's', 'v'));
  equal(result, response, 'provenance inchangée'); equal(result.contentHash, hash, 'hash non recalculé');
});

for (const state of ['RESERVED', 'ARTIFACT_READY', 'PUBLISHED'] as const) {
  test(`opération V11 conserve ${state} indépendamment du statut de version`, async () => {
    const c = clients(); const response: PublicationOperation = { state, publishedAt: state === 'PUBLISHED' ? '2026-10-23T10:00:00Z' : null,
      reservation: { id: 'operation', projectId: 'p', scenarioId: 's', versionId: 'v', actor: { id: 'actor', origin: 'SIMULATED' },
        requestHash: hash, contentHash: hash, preparationHash: hash, sourceSha256: hash, sourceBytes: 123,
        fileName: 'opaque.robot', reservedAt: '2026-10-23T09:59:00Z' } };
    c.backend.response = response;
    equal(await firstValueFrom(c.workflow.getPublicationOperation('p', 's', 'v')), response, 'état sans interprétation');
  });
}

const execution: VersionedRobotExecution = { id: 'ai-id', scenarioVersionId: 'v', projectId: 'p', environmentId: 'env', runnerExecutionId: null,
  status: 'STARTING', queuedAt: '2026-10-23T10:00:00Z', startedAt: null, finishedAt: null, exitCode: null, errorMessage: null,
  createdAt: '2026-10-23T10:00:00Z', updatedAt: '2026-10-23T10:00:00Z', replayedFromExecutionId: null };
for (const status of ['STARTING', 'QUEUED', 'RUNNING', 'PASSED', 'FAILED', 'ERROR', 'TIMED_OUT', 'UNKNOWN'] as const) {
  test(`état persistant ${status}, identifiants et valeurs nulles inchangés`, async () => {
    const c = clients(); const response = { ...execution, status }; c.backend.response = response;
    const result = await firstValueFrom(c.executions.get('p', 'ai-id'));
    equal(result, response, 'pas de conversion vers un modèle Runner'); equal(result.id, 'ai-id', 'UUID AI');
    equal(result.runnerExecutionId, null, 'UUID Runner nul'); equal(result.exitCode, null, 'code nul');
    equal(result.replayedFromExecutionId, null, 'origine nulle');
  });
}

test('rejeu retourne les identifiants exacts avec réponse HTTP 201 ou 200', async () => {
  const c = clients(); c.backend.response = { ...execution, id: 'replay-id', runnerExecutionId: 'runner-id', replayedFromExecutionId: 'source-id' };
  for (const status of [201, 200]) {
    c.backend.status = status;
    const result = await firstValueFrom(c.executions.replay('p', 'source-id', { idempotencyKey: 'stable-key' }));
    equal(result.id, 'replay-id', 'id'); equal(result.replayedFromExecutionId, 'source-id', 'source'); equal(result.runnerExecutionId, 'runner-id', 'Runner');
  }
});

test('métadonnées de rapport ne déclenchent aucun téléchargement ou statut PASSED', async () => {
  const c = clients(); const response = [{ id: 'r', executionId: 'ai-id', reportType: 'OUTPUT_XML', fileReference: 'opaque', sha256: hash, byteSize: 42, createdAt: '2026-10-23T10:00:00Z' }];
  c.backend.response = response; equal(await firstValueFrom(c.executions.reports('p', 'ai-id')), response, 'métadonnées intactes');
  equal(c.backend.requests.length, 1, 'pas de téléchargement implicite');
});

test('historique et liste scénario conservent les projections et la pagination du serveur', async () => {
  const c = clients(); c.backend.response = { content: [execution], page: 0, size: 25, totalElements: 1, sort: 'queuedAt,desc' };
  const page = await firstValueFrom(c.executions.history('p'));
  equal(page.content[0], execution, 'STARTING intact'); equal(page.page, 0, 'page zéro'); equal(page.totalElements, 1, 'total');
  c.backend.response = [execution];
  const list = await firstValueFrom(c.executions.listForScenario('p', 's'));
  equal(list[0], execution, 'projection identique');
});

test('clients inertes avant abonnement, sans lectures de stockage navigateur', () => {
  const c = clients(); c.preview.createPreview('p', { businessRequest: 'Besoin métier' }); c.workflow.publish('p', 's', 'v');
  c.executions.start('p', 's', 'v', { environmentId: 'env', idempotencyKey: 'key' });
  equal(c.backend.requests.length, 0, 'aucun appel avant abonnement');
  // Node has no browser sessionStorage: all clients above are usable without one.
});

test('jeton local explicite seulement sur les POST demandés, jamais identité ou secret Runner', async () => {
  const c = clients(); const options = { adminToken: 'test-local-token' };
  const calls: Observable<unknown>[] = [c.preview.analyze('p', { businessRequest: 'Besoin métier' }, options),
    c.preview.createPreview('p', { businessRequest: 'Besoin métier' }, options),
    c.preview.createDraft('p', { previewId: 'preview', businessName: 'Nom', businessDescription: 'Description' }, options),
    c.workflow.validateBusiness('p', 's', 'v', { expectedContentHash: hash, idempotencyKey: 'key' }, options),
    c.workflow.prepareSource('p', 's', 'v', { validationId: 'validation', expectedContentHash: hash }, options),
    c.workflow.publish('p', 's', 'v', options), c.executions.start('p', 's', 'v', { environmentId: 'env', idempotencyKey: 'key' }, options),
    c.executions.replay('p', 'e', { idempotencyKey: 'key' }, options), c.executions.refresh('p', 'e', options)];
  for (const call of calls) await firstValueFrom(call);
  for (const request of c.backend.requests) {
    equal(request.method, 'POST', 'jeton limité au POST explicite'); equal(request.headers.keys().length, 1, 'un seul header');
    equal(request.headers.get('X-EduPilot-Admin-Token'), 'test-local-token', 'header existant');
  }
  await firstValueFrom(c.executions.get('p', 'e'));
  equal(c.backend.requests[c.backend.requests.length - 1].headers.keys().length, 0, 'aucune propagation au GET suivant');
});

async function failureOf(call: Observable<unknown>): Promise<RobotWorkflowHttpError> {
  try { await firstValueFrom(call); } catch (error) {
    assert(error instanceof RobotWorkflowHttpError, 'erreur structurée attendue'); return error;
  }
  throw new Error('La requête aurait dû échouer');
}

const errorCases = [
  [401, 'ADMIN_TOKEN_INVALID'], [403, 'PROJECT_PERMISSION_DENIED'], [409, 'PROJECT_ROBOT_CATALOG_UNAVAILABLE'],
  [410, 'PREVIEW_EXPIRED'], [502, 'RUNNER_UNAVAILABLE'], [503, 'PUBLICATION_RECOVERABLE'], [504, 'RUNNER_TIMEOUT']
] as const;
for (const [status, code] of errorCases) {
  for (const format of ['object', 'text', 'blob'] as const) {
    test(`erreur HTTP ${status} ${format} : champs conservés sans rejeu`, async () => {
      const c = clients(); const body = { code, message: 'Message serveur exact', catalogEligibilityStatus: 'CATALOG_CERTIFICATION_EXPIRED' };
      c.backend.failure = new HttpErrorResponse({ status, error: format === 'object' ? body
        : format === 'text' ? JSON.stringify(body) : new Blob([JSON.stringify(body)], { type: 'application/json' }) });
      const error = await failureOf(format === 'blob' ? c.executions.getReport('p', 'e', 'report.html')
        : c.preview.createDraft('p', { previewId: 'preview', businessName: 'Nom', businessDescription: 'Description' }));
      equal(error.status, status, 'status'); equal(error.code, code, 'code'); equal(error.message, body.message, 'message');
      equal(error.catalogEligibilityStatus, body.catalogEligibilityStatus, 'V4'); equal(c.backend.requests.length, 1, 'aucun retry automatique');
    });
  }
}

for (const [index, body] of ['<html>Proxy indisponible</html>', 'JSON invalide {', null, 42, [], { code: 123, message: {}, catalogEligibilityStatus: 7 }, new Blob(['<html>Erreur</html>'])].entries()) {
  test(`erreur non JSON ou mal formée #${index + 1} : repli sûr`, async () => {
    const c = clients(); c.backend.failure = new HttpErrorResponse({ status: 503, error: body });
    const error = await failureOf(c.workflow.publish('p', 's', 'v'));
    equal(error.status, 503, 'status non perdu'); equal(error.code, 'HTTP_ERROR', 'aucun code backend inventé depuis le statut');
    equal(error.message, 'La requête a échoué.', 'pas de HTML interprété'); equal(error.catalogEligibilityStatus, undefined, 'éligibilité inconnue');
  });
}

test('éligibilité nulle et chaînes vides préservées, sans remplacement par vérité implicite', async () => {
  const c = clients(); c.backend.failure = new HttpErrorResponse({ status: 409, error: { code: '', message: '', catalogEligibilityStatus: null } });
  const error = await failureOf(c.workflow.prepareSource('p', 's', 'v', { validationId: 'validation', expectedContentHash: hash }));
  equal(error.code, '', 'code vide'); equal(error.message, '', 'message vide'); equal(error.catalogEligibilityStatus, null, 'éligibilité nulle');
});

test('absence de connexion et erreur inattendue restent structurées sans requête supplémentaire', async () => {
  for (const failure of [new HttpErrorResponse({ status: 0, error: new Error('network') }), new Error('inattendu')]) {
    const c = clients(); c.backend.failure = failure;
    const error = await failureOf(c.executions.refresh('p', 'e'));
    equal(error.status, 0, 'status'); equal(error.code, 'REQUEST_FAILED', 'repli client'); equal(c.backend.requests.length, 1, 'pas de retry');
  }
});

test('conflit publication et rapport absent conservent leurs codes sans heuristique', async () => {
  for (const [status, code] of [[409, 'PUBLICATION_IDEMPOTENCY_CONFLICT'], [404, 'PUBLICATION_OPERATION_NOT_FOUND'], [404, 'ROBOT_EXECUTION_NOT_FOUND']] as const) {
    const c = clients(); c.backend.failure = new HttpErrorResponse({ status, error: { code, message: code } });
    const error = await failureOf(c.workflow.getPublicationOperation('p', 's', 'v'));
    equal(error.status, status, 'status'); equal(error.code, code, 'code non reclassifié');
  }
});

test('non-régression : génération historique conserve route et corps', async () => {
  const backend = new RecordingBackend(); const service = new RobotScenarioService(new HttpClient(backend));
  const response = { schemaVersion: '1.0', plan: assembled.plan, fileName: 'historique.robot', robotSource: 'Source', published: true,
    projectId: 'p', environmentId: 'env', configurationVersion: 7 };
  backend.response = response;
  equal(await firstValueFrom(service.generate('Besoin historique', 'p', 'env')), response, 'réponse historique');
  equal(backend.requests[0].url, '/api/robot-scenarios/generate', 'route historique'); equal(backend.requests[0].method, 'POST', 'méthode');
  equal(backend.requests[0].serializeBody(), JSON.stringify({ scenario: 'Besoin historique', projectId: 'p', environmentId: 'env' }), 'corps historique');
  equal(backend.requests[0].headers.keys().length, 0, 'aucun jeton ajouté');
});

test('non-régression : exécution historique reste par suite, sans appel versionné', async () => {
  const backend = new RecordingBackend(); const service = new RobotExecutionService(new HttpClient(backend));
  await firstValueFrom(service.startExecution('historique.robot', 'p', 'env'));
  await firstValueFrom(service.getExecution('runner/id'));
  backend.response = new Blob(['xml']); await firstValueFrom(service.getReport('runner/id', 'output.xml'));
  equal(backend.requests[0].url, '/api/robot-executions', 'lancement historique');
  equal(backend.requests[0].serializeBody(), JSON.stringify({ suite: 'historique.robot', projectId: 'p', environmentId: 'env' }), 'corps historique');
  equal(backend.requests[1].url, '/api/robot-executions/runner%2Fid', 'UUID Runner historique');
  equal(backend.requests[2].url, '/api/robot-executions/runner%2Fid/reports/output.xml', 'rapport historique');
  for (const request of backend.requests) equal(request.headers.keys().length, 0, 'aucune authentification ajoutée');
});

test('non-régression : bibliothèque existante garde ses GET et son ancien contrat DRAFT', async () => {
  const backend = new RecordingBackend(); const service = new PersistedRobotScenarioService(new HttpClient(backend));
  await firstValueFrom(service.list('p')); await firstValueFrom(service.get('p', 's'));
  await firstValueFrom(service.versions('p', 's')); await firstValueFrom(service.version('p', 's', 'v'));
  await firstValueFrom(service.createDraft('p', 's', { baseVersionId: 'base', businessDescription: 'Description', name: 'Nom', steps: [] }));
  const urls = ['/api/test-projects/p/scenarios', '/api/test-projects/p/scenarios/s', '/api/test-projects/p/scenarios/s/versions',
    '/api/test-projects/p/scenarios/s/versions/v', '/api/test-projects/p/scenarios/s/versions'];
  backend.requests.forEach((request, i) => { equal(request.url, urls[i], 'route historique'); equal(request.method, i === 4 ? 'POST' : 'GET', 'méthode'); });
  equal(backend.requests[4].serializeBody(), JSON.stringify({ baseVersionId: 'base', businessDescription: 'Description', planJson: JSON.stringify({ schemaVersion: '1.0', name: 'Nom', steps: [] }) }), 'ancien contrat inchangé');
});

test('non-régression : consultation historique ne déclenche aucun refresh', async () => {
  const backend = new RecordingBackend(); const service = new RobotExecutionHistoryService(new HttpClient(backend));
  await firstValueFrom(service.history('p', { status: 'UNKNOWN', page: 0 })); await firstValueFrom(service.get('p', 'e'));
  await firstValueFrom(service.reports('p', 'e')); await firstValueFrom(service.compare('p', 'left', 'right'));
  equal(backend.requests[0].params.get('status'), 'UNKNOWN', 'statut inchangé'); equal(backend.requests[0].params.get('page'), '0', 'page');
  for (const request of backend.requests) { equal(request.method, 'GET', 'lecture seule'); equal(request.headers.keys().length, 0, 'sans jeton'); }
});

test('aucune requête directe Runner, aucun header HMAC et aucune origine configurable', () => {
  assert(allRequests.length > 0, 'requêtes examinées');
  for (const request of allRequests) {
    assert(request.url.startsWith('/api/test-projects/'), `URL hors AI : ${request.url}`);
    assert(!request.url.includes('/api/executions/verified'), 'Runner appelé');
    for (const header of request.headers.keys()) equal(header.toLowerCase(), 'x-edupilot-admin-token', 'aucun header d’identité ou Runner');
    equal(request.withCredentials, false, 'pas de mécanisme cookie ajouté');
  }
});

let failures = 0;
for (const { name, run } of tests) {
  try { await run(); console.log(`PASS ${name}`); }
  catch (error) { failures++; console.error(`FAIL ${name}`, error); }
}
console.log(`D1 : ${tests.length} exécutés, ${tests.length - failures} réussis, ${failures} échoués, 0 ignoré`);
if (failures) throw new Error(`${failures} test(s) D1 en échec`);
