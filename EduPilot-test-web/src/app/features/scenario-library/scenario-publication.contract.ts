import { BusinessValidationReceipt, PublicationOperation, ScenarioPreparationAudits, SourcePreparationReceipt } from '../../core/models/robot-scenario-workflow.models';
import { PersistedRobotScenarioVersion } from '../../core/models/persisted-robot-scenario.models';

type ObjectValue = Record<string, unknown>;
export interface VersionScope { projectId: string; scenarioId: string; versionId: string; }
function object(v: unknown): v is ObjectValue { return !!v && typeof v === 'object' && !Array.isArray(v); }
function text(v: unknown): v is string { return typeof v === 'string' && !!v; }
function hash(v: unknown): boolean { return typeof v === 'string' && /^[0-9a-f]{64}$/.test(v); }
function date(v: unknown): boolean { return text(v) && Number.isFinite(Date.parse(v)); }
function actor(v: unknown): boolean { return object(v) && text(v.id) && ['AUTHENTICATED','SIMULATED'].includes(v.origin as string); }
function scope(v: ObjectValue, s: VersionScope): boolean { return v.projectId === s.projectId && v.scenarioId === s.scenarioId && v.versionId === s.versionId; }
function validation(v: unknown, s: VersionScope): v is BusinessValidationReceipt {
  return object(v) && scope(v,s) && text(v.id) && hash(v.contentHash) && actor(v.actor) && text(v.idempotencyKey) && hash(v.requestHash) && date(v.validatedAt);
}
function preparation(v: unknown, s: VersionScope): v is SourcePreparationReceipt {
  return object(v) && scope(v,s) && text(v.validationId) && hash(v.contentHash) && actor(v.actor) && hash(v.requestHash) && hash(v.sourceSha256) &&
    Number.isSafeInteger(v.sourceBytes) && (v.sourceBytes as number)>0 && text(v.generatorVersion) && hash(v.certificationHash) && date(v.preparedAt);
}
export function isPreparationAudits(v: unknown, s: VersionScope): v is ScenarioPreparationAudits {
  if (!object(v) || !scope(v,s) || !Array.isArray(v.businessValidations) || !v.businessValidations.every(a=>validation(a,s))) return false;
  const ids=new Set(v.businessValidations.map(a=>a.id)); if(ids.size!==v.businessValidations.length)return false;
  const p=v.sourcePreparation;
  return p===null || preparation(p,s) && v.businessValidations.some(a=>a.id===p.validationId && a.contentHash===p.contentHash);
}
export function isPublicationOperation(v: unknown, s: VersionScope): v is PublicationOperation {
  if(!object(v)||!object(v.reservation))return false;
  const r=v.reservation;
  return ['RESERVED','ARTIFACT_READY','PUBLISHED'].includes(v.state as string) && scope(r,s) && text(r.id) && actor(r.actor) &&
    ['requestHash','contentHash','preparationHash','sourceSha256'].every(k=>hash(r[k])) && Number.isSafeInteger(r.sourceBytes) && (r.sourceBytes as number)>0 &&
    text(r.fileName) && date(r.reservedAt) && (v.state==='PUBLISHED'?date(v.publishedAt):v.publishedAt===null);
}
/** Cross-response presentation consistency, never an authorization or a replacement for server integrity checks. */
export function publicationConsistent(version: PersistedRobotScenarioVersion, audits: ScenarioPreparationAudits, op: PublicationOperation|null): boolean {
  const p=audits.sourcePreparation;
  if(p && (p.sourceSha256!==version.robotSourceSha256 || typeof version.robotSource!=='string'))return false;
  if(!op)return version.publicationStatus==='DRAFT';
  const r=op.reservation;
  if(!p||r.sourceSha256!==p.sourceSha256||r.sourceBytes!==p.sourceBytes||r.contentHash!==p.contentHash)return false;
  return op.state==='PUBLISHED'?version.publicationStatus==='PUBLISHED'&&version.publishedSuiteReference===r.fileName&&version.publishedAt===op.publishedAt
    :version.publicationStatus==='DRAFT'&&version.publishedSuiteReference===null&&version.publishedAt===null;
}
