import { ExecutionComparisonSnapshot, PersistedExecutionReportComparison, PersistedExecutionStatus, RobotExecutionComparison } from '../../core/models/robot-execution-history.models';

export type StatusTone = 'success'|'failure'|'neutral';
export interface BusinessDifference { label:string; left:string; right:string; state:'same'|'different'|'unavailable'; note?:string; }
export interface ReportComparisonRow { label:string; left:string; right:string; leftReport?:PersistedExecutionReportComparison; rightReport?:PersistedExecutionReportComparison; }

const REPORTS:[string,string][]=[['REPORT_HTML','Rapport HTML'],['LOG_HTML','Journal HTML'],['OUTPUT_XML','Résultat XML']];

/** UI-only selection state, deliberately independent of the current history page. */
export class ExecutionComparisonSelection {
  readonly ids = new Set<string>();
  toggle(id:string, checked:boolean): 'selected'|'deselected'|'limit' {
    if (!checked) { this.ids.delete(id); return 'deselected'; }
    if (this.ids.has(id)) return 'selected';
    if (this.ids.size === 2) return 'limit';
    this.ids.add(id); return 'selected';
  }
  clear():void { this.ids.clear(); }
  pair():[string,string]|undefined { return this.ids.size===2 ? Array.from(this.ids) as [string,string] : undefined; }
}

export function comparisonErrorMessage(status:number):string {
  return status===404?'Exécution introuvable dans ce projet.':status===400?'Comparaison invalide.':'Comparaison indisponible.';
}
export function toggleTechnicalDetails(open:boolean):boolean { return !open; }
export function statusLabel(status:PersistedExecutionStatus|string|null|undefined):string {
  return ({PASSED:'Réussi',FAILED:'Échec',QUEUED:'En attente',RUNNING:'En cours',STARTING:'Démarrage',UNKNOWN:'État inconnu'} as Record<string,string>)[status ?? ''] ?? (status || 'Indisponible');
}
export function statusTone(status:PersistedExecutionStatus|string|null|undefined):StatusTone {
  return status==='PASSED'?'success':status==='FAILED'?'failure':'neutral';
}
export function shortId(value:string|null|undefined):string { return value ? `${value.slice(0,8)}…${value.slice(-4)}` : 'Indisponible'; }
export function formatLocalDate(value:string|null|undefined):string {
  if(!value)return 'Indisponible'; const date=new Date(value); return Number.isNaN(date.getTime())?'Indisponible':new Intl.DateTimeFormat('fr-FR',{dateStyle:'medium',timeStyle:'medium'}).format(date);
}
export function formatDuration(value:number|null|undefined):string {
  if(value===null||value===undefined||!Number.isFinite(value)||value<0)return 'Indisponible';
  const seconds=value/1000; if(seconds<60)return `${seconds.toLocaleString('fr-FR',{maximumFractionDigits:2})} s`;
  const minutes=Math.floor(seconds/60); return `${minutes} min ${Math.round(seconds%60)} s`;
}
export function formatBytes(value:number):string { return value<1024?`${value} o`:`${(value/1024).toLocaleString('fr-FR',{maximumFractionDigits:1})} Ko`; }
export function reportRows(left:ExecutionComparisonSnapshot,right:ExecutionComparisonSnapshot):ReportComparisonRow[] {
  const find=(reports:PersistedExecutionReportComparison[],type:string)=>reports.find(report=>report.reportType===type);
  const cell=(report?:PersistedExecutionReportComparison)=>report?`Métadonnées enregistrées — ${formatBytes(report.byteSize)}`:'Aucune métadonnée enregistrée';
  return REPORTS.map(([type,label])=>{const leftReport=find(left.reports,type),rightReport=find(right.reports,type);return {label,left:cell(leftReport),right:cell(rightReport),leftReport,rightReport};});
}
export function businessDifferences(comparison:RobotExecutionComparison):BusinessDifference[] {
  const {left,right}=comparison; const changed=(key:string)=>comparison.differences.some(difference=>difference.field===key);
  const value=(same:boolean,leftValue:string,rightValue:string):BusinessDifference=>({label:'',left:leftValue,right:rightValue,state:same?'same':'different'});
  const fingerprint=(label:string,key:'robotPlanSha256'|'robotSourceSha256',changedLabel:string,note:string):BusinessDifference=>{
    if(!left[key]||!right[key]) return {label,left:left[key]?'Enregistrée':'Indisponible',right:right[key]?'Enregistrée':'Indisponible',state:'unavailable',note};
    const same=!changed(key); return {label,left:same?'Identique':'Modifié',right:same?'Identique':changedLabel,state:same?'same':'different',note};
  };
  const result=value(!changed('status'),statusLabel(left.status),statusLabel(right.status));result.label='Résultat';
  const version=value(!changed('scenarioVersionId')&&!changed('scenarioVersionNumber'),versionLabel(left),versionLabel(right));version.label='Version';
  const duration=value(!changed('durationMillis'),formatDuration(left.durationMillis),formatDuration(right.durationMillis));duration.label='Durée';
  const environment=value(!changed('environmentId'),shortId(left.environmentId),shortId(right.environmentId));environment.label='Environnement';
  const plan=fingerprint('Plan de test','robotPlanSha256','Modifié','Une empreinte différente signifie seulement que le contenu persistant diffère.');
  const source=fingerprint('Source Robot','robotSourceSha256','Modifiée','Une empreinte différente ne permet pas d’identifier les instructions modifiées.');
  const catalog=value(!changed('catalogConfigurationVersion'),String(left.catalogConfigurationVersion ?? 'Indisponible'),String(right.catalogConfigurationVersion ?? 'Indisponible'));catalog.label='Catalogue Robot';
  return [result,version,duration,environment,plan,source,catalog];
}
export function versionLabel(snapshot:ExecutionComparisonSnapshot):string { return snapshot.scenarioVersionNumber===null||snapshot.scenarioVersionNumber===undefined?'Indisponible':`V${snapshot.scenarioVersionNumber}`; }
export function technicalRows():{key:string;label:string}[] { return [
  {key:'id',label:'UUID exécution'},{key:'scenarioId',label:'UUID scénario'},{key:'scenarioVersionId',label:'UUID version'},
  {key:'environmentId',label:'UUID environnement'},{key:'queuedAt',label:'Mise en file (ISO)'},{key:'startedAt',label:'Début (ISO)'},
  {key:'finishedAt',label:'Fin (ISO)'},{key:'robotPlanSha256',label:'SHA-256 plan'},{key:'robotSourceSha256',label:'SHA-256 source'},
  {key:'catalogConfigurationVersion',label:'Configuration catalogue'},{key:'exitCode',label:'Code de sortie'},{key:'errorMessage',label:'Message d’erreur'}
]; }
export function comparisonRows():{key:string;label:string;kind:'date'|'duration'|'text'}[] { return [
  {key:'status',label:'Résultat',kind:'text'},{key:'scenarioVersionNumber',label:'Version',kind:'text'},
  {key:'environmentId',label:'Environnement',kind:'text'},{key:'queuedAt',label:'Mise en file',kind:'date'},
  {key:'startedAt',label:'Début',kind:'date'},{key:'finishedAt',label:'Fin',kind:'date'},
  {key:'durationMillis',label:'Durée',kind:'duration'},{key:'catalogConfigurationVersion',label:'Configuration catalogue',kind:'text'},
  {key:'robotPlanSha256',label:'Plan de test',kind:'text'},{key:'robotSourceSha256',label:'Source Robot',kind:'text'},
  {key:'exitCode',label:'Code de sortie',kind:'text'},{key:'errorMessage',label:'Message d’erreur',kind:'text'}
]; }
