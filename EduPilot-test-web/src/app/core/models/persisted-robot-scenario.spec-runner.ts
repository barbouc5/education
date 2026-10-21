import { draftFromVersion } from './persisted-robot-scenario.models';

function assert(value: unknown, message: string): asserts value { if (!value) throw new Error(message); }
const version = {
  id: 'v1', scenarioId: 's1', projectId: 'p1', versionNumber: 1, catalogConfigurationVersion: 3,
  publicationStatus: 'PUBLISHED' as const, publishedSuiteReference: 'scenario-v1.robot', publishedAt: '2026-01-01T00:00:00Z',
  createdAt: '2026-01-01T00:00:00Z', businessDescription: 'Vérifier les cours', robotSource: '*** Test Cases ***',
  robotSourceSha256: 'a'.repeat(64), robotPlanJson: '{"schemaVersion":"1.0","name":"Cours","steps":[{"keyword":"Verifier le titre de page","arguments":["Cours"]}]}'
};
const draft = draftFromVersion(version);
assert(draft.baseVersionId === 'v1', 'version de base perdue');
assert(draft.steps[0].arguments[0] === 'Cours', 'argument perdu');
draft.steps[0].arguments[0] = 'Classes';
assert(JSON.parse(version.robotPlanJson).steps[0].arguments[0] === 'Cours', 'version publiée mutée');
let rejected = false;
try { draftFromVersion({ ...version, robotPlanJson: '{}' }); } catch { rejected = true; }
assert(rejected, 'plan invalide accepté');
console.log('persisted robot scenario model tests passed');
