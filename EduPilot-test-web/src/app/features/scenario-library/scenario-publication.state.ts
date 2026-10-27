import { Subscription, catchError, forkJoin, of, throwError } from 'rxjs';
import { PersistedRobotScenario, PersistedRobotScenarioVersion } from '../../core/models/persisted-robot-scenario.models';
import { PublicationOperation, ScenarioPreparationAudits } from '../../core/models/robot-scenario-workflow.models';
import { ScenarioVersionProvenance, persistedRobotPlan, sameRobotPlan } from '../../core/models/scenario-provenance.models';
import { RobotScenarioWorkflowApiService } from '../../core/services/robot-scenario-workflow-api.service';
import { LocalWorkflowRequestOptions, RobotWorkflowHttpError } from '../../core/services/robot-workflow-http';
import { ScenarioVersionMutationGate } from './scenario-version-mutation-gate';
import { isPreparationAudits, isPublicationOperation, publicationConsistent } from './scenario-publication.contract';

export class ScenarioPublicationSession {
  audits?: ScenarioPreparationAudits;
  operation?: PublicationOperation|null;
  version: PersistedRobotScenarioVersion;
  origin: ScenarioVersionProvenance;
  loading=false;
  pending=false;
  confirmed=false;
  loaded=false;
  message='';
  notice='';
  blockedByServer=false;
  private requests=new Subscription();
  private disposed=false;
  constructor(private readonly api: RobotScenarioWorkflowApiService, readonly scenario: PersistedRobotScenario,
              version: PersistedRobotScenarioVersion, origin: ScenarioVersionProvenance,
              private readonly gate: ScenarioVersionMutationGate,
              private readonly versionRead: (v: PersistedRobotScenarioVersion)=>void=()=>{}) { this.version=version;this.origin=origin; }
  get busy(): boolean { return this.loading||this.pending||this.gate.busy; }
  get published(): boolean { return this.loaded&&this.version.publicationStatus==='PUBLISHED'&&this.operation?.state==='PUBLISHED'; }
  get canRequest(): boolean {
    return this.loaded&&!this.busy&&!this.disposed&&!this.blockedByServer&&this.confirmed&&this.origin.kind==='DETERMINISTIC'&&
      this.scenario.status==='ACTIVE'&&this.version.publicationStatus==='DRAFT'&&!!this.audits?.sourcePreparation&&
      (this.operation===null||this.operation?.state==='RESERVED'||this.operation?.state==='ARTIFACT_READY');
  }
  load(initial=false): void {
    if(this.loading||this.pending||this.disposed)return;
    this.loading=true;this.loaded=false;this.confirmed=false;this.message='';this.audits=undefined;this.operation=undefined;
    const {projectId,scenarioId,id:versionId}=this.version, scope={projectId,scenarioId,versionId};
    const operation=this.api.getPublicationOperation(projectId,scenarioId,versionId).pipe(catchError((e:unknown)=>
      e instanceof RobotWorkflowHttpError&&e.status===404&&e.code==='PUBLICATION_OPERATION_NOT_FOUND'?of(null):throwError(()=>e)));
    this.requests.add(forkJoin({version:initial?of(this.version):this.api.getVersion(projectId,scenarioId,versionId),
      origin:initial?of(this.origin):this.api.getProvenance(projectId,scenarioId,versionId),
      audits:this.api.getPreparationAudits(projectId,scenarioId,versionId),operation}).subscribe({
        next:result=>{
          if(this.disposed)return;
          const v=result.version, plan=typeof v?.robotPlanJson==='string'?persistedRobotPlan(v.robotPlanJson):undefined;
          if(!v||v.projectId!==projectId||v.scenarioId!==scenarioId||v.id!==versionId||!['DRAFT','PUBLISHED'].includes(v.publicationStatus)||
            result.origin.kind!=='DETERMINISTIC'||!plan||!sameRobotPlan(plan,result.origin.robotPlanAssembly.plan)||
            v.catalogConfigurationVersion!==result.origin.robotPlanAssembly.catalogConfigurationVersion||!isPreparationAudits(result.audits,scope)||
            result.operation!==null&&!isPublicationOperation(result.operation,scope)||!publicationConsistent(v,result.audits,result.operation)) {
            this.message='Lectures de publication incohérentes ou incomplètes. Aucun nouvel état ni autorisation n’est déduit.'; return;
          }
          this.version=v;this.origin=result.origin;this.audits=result.audits;this.operation=result.operation;this.loaded=true;
        },error:e=>{if(!this.disposed){this.message=publicationError(e);this.finishRead();}},
        complete:()=>{if(!this.disposed){this.finishRead();if(this.loaded)this.versionRead(this.version);}}
      }));
  }
  refresh(): void { if(!this.busy){this.blockedByServer=false;this.notice='';this.load();} }
  publish(options?: LocalWorkflowRequestOptions): void {
    if(!this.canRequest||!this.gate.acquire(this))return;
    this.pending=true;this.confirmed=false;this.notice='';
    const {projectId,scenarioId,id}=this.version;
    let response=false;
    this.requests.add(this.api.publish(projectId,scenarioId,id,options).subscribe({
      next:()=>{if(!this.disposed&&!response){response=true;this.reconcile('Réponse de publication reçue. Confirmation par relecture de la version et de V11.');}},
      error:e=>{if(!this.disposed){response=true;const ambiguous=!(e instanceof RobotWorkflowHttpError)||e.status===0||e.status>=500;
        this.blockedByServer=!ambiguous;this.reconcile((ambiguous?'Résultat de publication inconnu. Aucun POST ne sera répété automatiquement. ':'')+publicationError(e));}},
      complete:()=>{if(!this.disposed&&!response)this.reconcile('Réponse sans version. Résultat inconnu ; aucun POST automatique.');}
    }));
  }
  private reconcile(notice:string): void { this.pending=false;this.notice=notice;this.load(); }
  private finishRead(): void { this.loading=false;this.gate.release(this); }
  dispose(): void { this.disposed=true;this.requests.unsubscribe();this.gate.release(this);this.audits=undefined;this.operation=undefined;this.confirmed=false;this.loaded=false; }
}
export function publicationError(e:unknown):string {
  return e instanceof RobotWorkflowHttpError?`${e.code} (HTTP ${e.status})${e.catalogEligibilityStatus?' — '+e.catalogEligibilityStatus:''} : ${e.message}`
    :'Lecture ou réponse réseau indisponible. Aucun état de publication confirmé.';
}
