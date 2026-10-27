import { CommonModule } from '@angular/common';
import { Component, OnDestroy, OnInit, inject } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Subject, combineLatest, firstValueFrom, forkJoin, takeUntil } from 'rxjs';
import { RobotReportType } from '../../core/models/robot-execution.models';
import { VersionedExecutionReport, VersionedRobotExecution } from '../../core/models/versioned-robot-execution.models';
import { ProjectContextService } from '../../core/services/project-context.service';
import { VersionedRobotExecutionApiService } from '../../core/services/versioned-robot-execution-api.service';
import { TestProjectService } from '../../core/services/test-project.service';
import { RobotWorkflowHttpError } from '../../core/services/robot-workflow-http';
import { verifyReportBlob } from './verified-report';

@Component({
  selector: 'app-execution-detail', standalone: true, imports: [CommonModule, RouterLink],
  template: `<main>
    <h1>Détail de l’exécution</h1><a [routerLink]="returnRoute" [queryParams]="returnContext">Retour au Workflow Center</a>
    <p *ngIf="loading" role="status">Chargement de l’exécution persistée…</p>
    <p *ngIf="error" role="alert" class="error">{{error}}</p>
    <ng-container *ngIf="execution as e">
      <section><h2>{{e.id}}</h2><p>Statut serveur : <strong>{{e.status}}</strong></p>
        <p>Version {{e.scenarioVersionId}} · Environnement {{e.environmentId}}</p>
        <p>En file {{e.queuedAt | date:'medium'}}</p><p>Démarrée {{e.startedAt ? (e.startedAt | date:'medium') : '—'}} · Terminée {{e.finishedAt ? (e.finishedAt | date:'medium') : '—'}}</p>
        <p>Code de sortie : {{e.exitCode ?? '—'}}</p><p *ngIf="e.errorMessage">Erreur : {{e.errorMessage}}</p>
        <p *ngIf="e.replayedFromExecutionId">Rejeu explicite de {{e.replayedFromExecutionId}}</p>
      </section>
      <button type="button" (click)="refresh()" [disabled]="busy">Actualiser depuis le serveur</button>
      <button type="button" *ngIf="e.status==='PASSED'||e.status==='FAILED'" (click)="replay()" [disabled]="busy">Rejouer explicitement</button>
      <button type="button" *ngIf="replayAmbiguous" (click)="retryReplay()" [disabled]="busy">Répéter explicitement ce rejeu avec la même clé</button>
      <h2>Rapports persistés</h2><p *ngIf="reportsLoading" role="status">Chargement des métadonnées…</p>
      <ul><li *ngFor="let report of reports">
        {{label(report.reportType)}} — {{report.byteSize}} octets — SHA-256 {{report.sha256}}
        <button *ngIf="downloadType(report.reportType) as type" type="button" (click)="download(report,type)" [disabled]="busy">Télécharger {{report.reportType}}</button>
      </li></ul><p *ngIf="!reports.length&&!reportsLoading">Aucune métadonnée de rapport disponible.</p>
      <p>Les rapports HTML ne sont jamais affichés dans cette application. Chaque téléchargement est contrôlé contre la taille et l’empreinte persistées.</p>
      <a [routerLink]="['/execution-history']" [queryParams]="returnContext">Sélectionner deux exécutions pour les comparer</a>
    </ng-container>
  </main>`,
  styles: [`main{display:grid;gap:14px}section{padding:18px;background:var(--color-bg-surface);border-radius:12px}button{margin:8px;padding:8px}.error{color:var(--color-status-danger-text)}a:focus-visible,button:focus-visible{outline:2px solid var(--color-accent-indigo);outline-offset:3px}`]
})
export class ExecutionDetailComponent implements OnInit, OnDestroy {
  private readonly route=inject(ActivatedRoute); private readonly context=inject(ProjectContextService);
  private readonly router=inject(Router);
  private readonly api=inject(VersionedRobotExecutionApiService); private readonly destroy$=new Subject<void>();
  private readonly projects=inject(TestProjectService);
  private generation=0; private projectId=''; private executionId=''; private replayKey?:string; private requestedProjectId?:string;
  execution?:VersionedRobotExecution; reports:VersionedExecutionReport[]=[]; loading=true; reportsLoading=true; busy=false; error='';
  get returnContext(): Record<string, string> {
    const query = this.route.snapshot?.queryParamMap;
    const params: Record<string, string> = { projectId: this.projectId || query?.get('projectId') || '' };
    const scenarioId = query?.get('scenarioId'), versionId = query?.get('versionId');
    if (scenarioId) params['scenarioId'] = scenarioId;
    if (versionId) params['versionId'] = versionId;
    return params;
  }
  get returnRoute(): string { return this.returnContext['scenarioId'] ? '/scenarios' : '/execution-history'; }
  ngOnInit():void {
    this.route.queryParamMap.pipe(takeUntil(this.destroy$)).subscribe(query => {
      this.requestedProjectId = query.get('projectId') ?? undefined;
      this.selectLinkedProject();
    });
    this.context.projects$.pipe(takeUntil(this.destroy$)).subscribe(() => this.selectLinkedProject());
    combineLatest([this.context.project$,this.route.paramMap,this.route.queryParamMap]).pipe(takeUntil(this.destroy$)).subscribe(([project,params,query])=>{
      const generation=++this.generation;this.execution=undefined;this.reports=[];this.error='';this.loading=true;this.reportsLoading=true;this.busy=false;this.replayKey=undefined;
      this.projectId=params.get('projectId')??query.get('projectId')??project?.id??''; this.executionId=params.get('executionId')??'';
      if(!project||project.id!==this.projectId||!this.executionId){this.loading=false;this.reportsLoading=false;this.error=this.requestedProjectId&&!this.context.projects$.value.some(item=>item.id===this.requestedProjectId)
        ? `Le projet demandé (${this.requestedProjectId}) est absent ou inaccessible.` : 'Sélectionnez le projet correspondant à cette exécution dans Historique ou Scénarios.';return;}
      this.load(generation);
    });
  }
  private selectLinkedProject():void {
    const projectId=this.requestedProjectId;if(!projectId||this.context.project$.value?.id===projectId)return;
    const project=this.context.projects$.value.find(item=>item.id===projectId);if(project)this.context.selectProject(project);
  }
  private load(generation:number):void {
    const project=this.projectId,id=this.executionId;
    forkJoin({execution:this.api.get(project,id),reports:this.api.reports(project,id)}).pipe(takeUntil(this.destroy$)).subscribe({
      next:result=>{if(generation!==this.generation||project!==this.context.project$.value?.id)return;
        if(result.execution.id!==id||result.execution.projectId!==project||result.reports.some(r=>r.executionId!==id)) {this.error='Les données retournées ne correspondent pas à cette exécution.';this.loading=false;this.reportsLoading=false;return;}
        this.execution=result.execution;this.reports=result.reports;this.loading=false;this.reportsLoading=false;},
      error:(e:unknown)=>{if(generation===this.generation){this.error=executionError(e);this.loading=false;this.reportsLoading=false;}}
    });
  }
  refresh():void {if(this.busy||!this.projectId||!this.executionId)return;const generation=this.generation;this.busy=true;this.error='';
    this.api.refresh(this.projectId,this.executionId,{adminToken:this.projects.getAdminToken()}).pipe(takeUntil(this.destroy$)).subscribe({next:value=>{if(generation!==this.generation)return;this.busy=false;
      if(value.id!==this.executionId||value.projectId!==this.projectId){this.error='Le reçu de rafraîchissement est incohérent.';return;}this.execution=value;this.api.reports(this.projectId,this.executionId).pipe(takeUntil(this.destroy$)).subscribe({next:rows=>{if(generation===this.generation&&rows.every(r=>r.executionId===this.executionId))this.reports=rows;},error:()=>{if(generation===this.generation)this.error='État actualisé, mais métadonnées de rapports indisponibles.';}});},error:(e:unknown)=>{if(generation===this.generation){this.busy=false;this.error=executionError(e);}}});
  }
  replay():void {if(this.busy||!this.execution||!['PASSED','FAILED'].includes(this.execution.status))return;
    if(!globalThis.confirm('Créer une nouvelle exécution depuis cette exécution ?'))return;
    this.replayKey=globalThis.crypto?.randomUUID?.()??`${Date.now()}-${Math.random().toString(16).slice(2)}`;this.submitReplay();
  }
  get replayAmbiguous():boolean{return !!this.replayKey&&!this.busy;}
  retryReplay():void {if(this.replayKey&&!this.busy)this.submitReplay();}
  private submitReplay():void {const generation=this.generation,key=this.replayKey;if(!key)return;this.busy=true;this.error='';
    this.api.replay(this.projectId,this.executionId,{idempotencyKey:key},{adminToken:this.projects.getAdminToken()}).pipe(takeUntil(this.destroy$)).subscribe({next:value=>{if(generation!==this.generation)return;this.busy=false;
      if(value.replayedFromExecutionId!==this.executionId){this.error='Le reçu ne confirme pas le lien de rejeu attendu.';return;}this.replayKey=undefined;
      void this.router.navigate(['/execution-history',value.id],{queryParams:{projectId:this.projectId}});},error:(e:unknown)=>{if(generation===this.generation){this.busy=false;this.error=`Résultat du rejeu non confirmé : ${executionError(e)}`;}}});
  }
  downloadType(type:string):RobotReportType|undefined{return type==='REPORT_HTML'?'report.html':type==='LOG_HTML'?'log.html':type==='OUTPUT_XML'?'output.xml':undefined;}
  label(type:string):string{return type==='REPORT_HTML'?'report.html':type==='LOG_HTML'?'log.html':type==='OUTPUT_XML'?'output.xml':type;}
  async download(metadata:VersionedExecutionReport,type:RobotReportType):Promise<void>{
    if(this.busy)return;this.busy=true;this.error='';
    try{const blob=await firstValueFrom(this.api.getReport(this.projectId,this.executionId,type));
      await verifyReportBlob(blob,metadata);
      const url=URL.createObjectURL(blob);const anchor=document.createElement('a');anchor.href=url;anchor.download=type;anchor.rel='noopener';anchor.click();setTimeout(()=>URL.revokeObjectURL(url),1000);
    }catch(e){this.error=e instanceof RobotWorkflowHttpError?executionError(e):e instanceof Error?`Téléchargement refusé : ${e.message}`:'Téléchargement du rapport refusé.';}finally{this.busy=false;}
  }
  ngOnDestroy():void{this.generation++;this.destroy$.next();this.destroy$.complete();}
}
function executionError(error:unknown):string {if(!(error instanceof RobotWorkflowHttpError))return 'Le résultat n’est pas confirmé. Rechargez explicitement les données.';
  return error.status===401||error.status===403?'Accès refusé au projet ou à cette exécution.':error.status===404?'Exécution ou rapport introuvable.':error.status===409?'Le serveur a refusé l’opération pour conflit ou intégrité.':error.status===0?'Connexion interrompue ; le résultat reste incertain.':`Opération indisponible (${error.code}, HTTP ${error.status}).`;}
