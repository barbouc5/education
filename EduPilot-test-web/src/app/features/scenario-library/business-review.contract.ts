import { PersistedRobotScenario, PersistedRobotScenarioVersion } from '../../core/models/persisted-robot-scenario.models';
import { BusinessValidationReceipt, ScenarioBusinessReview, SourcePreparationReceipt, isAssembled } from '../../core/models/robot-scenario-workflow.models';
import { sameRobotPlan, persistedRobotPlan } from '../../core/models/scenario-provenance.models';

type ObjectValue = Record<string, unknown>;
function object(v: unknown): v is ObjectValue { return !!v && typeof v === 'object' && !Array.isArray(v); }
function text(v: unknown): v is string { return typeof v === 'string' && v.length > 0; }
function strings(v: unknown): boolean { return Array.isArray(v) && v.every(s => typeof s === 'string'); }
function nullable(v: unknown): boolean { return v === null || typeof v === 'string'; }
export function sha256(v: unknown): v is string { return typeof v === 'string' && /^[0-9a-f]{64}$/.test(v); }
function date(v: unknown): boolean { return text(v) && Number.isFinite(Date.parse(v)); }
function actor(v: unknown): boolean { return object(v) && text(v.id) && ['AUTHENTICATED', 'SIMULATED'].includes(v.origin as string); }
function scope(v: ObjectValue, projectId: string, scenarioId: string, versionId: string): boolean {
  return v.projectId === projectId && v.scenarioId === scenarioId && v.versionId === versionId;
}
/** Transport coherence only. Current permissions, integrity and V4 remain server decisions. */
export function validReview(value: unknown, scenario: PersistedRobotScenario, version: PersistedRobotScenarioVersion): value is ScenarioBusinessReview {
  if (!object(value) || !scope(value, version.projectId, scenario.id, version.id) || !sha256(value.contentHash) ||
      value.businessName !== scenario.businessName || value.businessDescription !== version.businessDescription) return false;
  if (value.generationMode === 'DETERMINISTIC') return validDeterministicReview(value, version);
  if (value.deterministicProvenance != null || !object(value.provenance)) return false;
  const e = value.provenance, u = e.understanding, validation = e.validation;
  const stored = persistedRobotPlan(version.robotPlanJson);
  const presented = persistedRobotPlan(JSON.stringify(value.plan));
  if (!stored || e.schemaVersion !== 1 || !text(e.id) || e.projectId !== version.projectId || !actor(e.actor) ||
      !date(e.createdAt) || !date(e.expiresAt) || typeof e.businessRequest !== 'string' || !sha256(e.catalogHash) || !sha256(e.certificationHash) ||
      !isAssembled(e.assembly) || e.assembly.projectId !== version.projectId || e.assembly.catalogConfigurationVersion !== version.catalogConfigurationVersion ||
      !presented || !sameRobotPlan(stored, e.assembly.plan) || !sameRobotPlan(presented, e.assembly.plan) ||
      !object(u) || !nullable(u.intent) || !['preconditions','testData','assertions','ambiguities','clarificationQuestions','assumptions','missingInformation'].every(k => strings(u[k])) ||
      !Array.isArray(u.steps) || !u.steps.every(s => object(s) && nullable(s.action) && strings(s.data) && nullable(s.assertion)) ||
      !object(validation) || validation.status !== 'COMPLETE' || !strings(validation.clarificationQuestions) || !Array.isArray(validation.issues) ||
      !validation.issues.every(i => object(i) && text(i.code) && nullable(i.field) && typeof i.message === 'string' && i.blocking === false)) return false;
  return true;
}
function validDeterministicReview(value: ObjectValue, version: PersistedRobotScenarioVersion): boolean {
  const e = value.deterministicProvenance;
  if (value.provenance != null || !object(e) || ![1, 2, 3].includes(e.schemaVersion as number) || !text(e.id) ||
      e.projectId !== version.projectId || e.generationMode !== 'DETERMINISTIC' || !actor(e.actor) ||
      !date(e.createdAt) || !date(e.expiresAt) || !text(e.scenarioName) || !nullable(e.businessDescription) ||
      e.catalogConfigurationVersion !== version.catalogConfigurationVersion || !sha256(e.catalogHash) ||
      !text(e.registryVersion) || !text(e.mappingRulesetVersion) || !text(e.integrityKeyId) ||
      !Array.isArray(e.structuredSteps) || (e.schemaVersion === 3 ? e.structuredSteps.length !== 0 : !e.structuredSteps.length) || !e.structuredSteps.every(s => object(s) && text(s.capability) &&
        object(s.parameters) && Object.values(s.parameters).every(v => typeof v === 'string')) ||
      !object(e.mapping) || e.mapping.projectId !== e.projectId || e.mapping.catalogConfigurationVersion !== e.catalogConfigurationVersion ||
      e.mapping.registryVersion !== e.registryVersion || e.mapping.mappingRulesetVersion !== e.mappingRulesetVersion ||
      !isAssembled(e.assembly) || e.assembly.projectId !== version.projectId ||
      e.assembly.catalogConfigurationVersion !== version.catalogConfigurationVersion ||
      e.assembly.registryVersion !== e.registryVersion || e.assembly.mappingRulesetVersion !== e.mappingRulesetVersion) return false;
  const stored = persistedRobotPlan(version.robotPlanJson), presented = persistedRobotPlan(JSON.stringify(value.plan));
  if (!stored || !presented || !sameRobotPlan(stored, e.assembly.plan) || !sameRobotPlan(presented, e.assembly.plan)) return false;
  if (e.schemaVersion === 3 && (e.registryVersion !== 'V4_CATALOG_SELECTION_1' || e.mappingRulesetVersion !== 'HUMAN_VALIDATED_CATALOG_1')) return false;
  if (e.schemaVersion === 1 || e.schemaVersion === 3) return e.logicalCatalog == null && sha256(e.certificationAttestationHash) && sha256(e.certificationManifestHash) && date(e.certificationVerifiedAt) && date(e.certificationExpiresAt);
  const c = e.logicalCatalog;
  return e.certificationAttestationHash === null && e.certificationManifestHash === null && e.certificationVerifiedAt === null && e.certificationExpiresAt === null &&
    object(c) && c.projectId === version.projectId && c.configurationVersion === version.catalogConfigurationVersion &&
    object(c.profile) && text(c.profile.catalogVersion) && text(c.profile.testSetupKeyword) && text(c.profile.testTeardownKeyword) &&
    Array.isArray(c.resources) && c.resources.length > 0 && c.resources.every(r => object(r) && text(r.id) && text(r.relativePath) && Number.isSafeInteger(r.importOrder)) &&
    Array.isArray(c.keywords) && c.keywords.length > 0 && c.keywords.every(k => object(k) && text(k.id) && text(k.resourceId) && text(k.name) && Array.isArray(k.arguments));
}

export function validValidation(value: unknown, review: ScenarioBusinessReview, key: string): value is BusinessValidationReceipt {
  return object(value) && scope(value, review.projectId, review.scenarioId, review.versionId) && text(value.id) &&
    value.contentHash === review.contentHash && value.idempotencyKey === key && actor(value.actor) && sha256(value.requestHash) && date(value.validatedAt);
}
export function validPreparation(value: unknown, review: ScenarioBusinessReview, validationId: string): value is SourcePreparationReceipt {
  return object(value) && scope(value, review.projectId, review.scenarioId, review.versionId) && value.validationId === validationId &&
    value.contentHash === review.contentHash && actor(value.actor) && sha256(value.requestHash) && sha256(value.sourceSha256) &&
    Number.isSafeInteger(value.sourceBytes) && (value.sourceBytes as number) > 0 && text(value.generatorVersion) && sha256(value.certificationHash) && date(value.preparedAt);
}
