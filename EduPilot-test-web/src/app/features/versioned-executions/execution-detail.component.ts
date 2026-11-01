import { SecurityActionDirective } from '../../shared/ui/security-action.directive';
import { PageHeaderComponent } from '../../shared/ui/page-header.component';
import { UiStateComponent } from '../../shared/ui/ui-state.component';
import { UiMessageComponent } from '../../shared/ui/ui-message.component';
import { StatusBadgeComponent } from '../../shared/ui/status-badge.component';
import { FrenchDatePipe } from '../../shared/ui/french-date.pipe';
import { CommonModule } from '@angular/common';
import { Component, OnDestroy, OnInit, inject } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Subject, Subscription, combineLatest, firstValueFrom, takeUntil } from 'rxjs';
import { RobotReportType } from '../../core/models/robot-execution.models';
import { VersionedExecutionReport, VersionedRobotExecution } from '../../core/models/versioned-robot-execution.models';
import { ProjectContextService } from '../../core/services/project-context.service';
import { VersionedRobotExecutionApiService } from '../../core/services/versioned-robot-execution-api.service';
import { TestProjectService } from '../../core/services/test-project.service';
import { RobotWorkflowHttpError } from '../../core/services/robot-workflow-http';
import { verifyReportBlob } from './verified-report';
import { ExecutionTrackingService, executionIsActive } from './execution-tracking.service';
import { executionError } from './execution-feedback';

@Component({
  selector: 'app-execution-detail', standalone: true, imports: [SecurityActionDirective, CommonModule, PageHeaderComponent, UiStateComponent, UiMessageComponent, StatusBadgeComponent, FrenchDatePipe, RouterLink],
  template: `<section class="execution-detail">
    <app-page-header eyebrow="Exécutions" title="Détail de l’exécution" subtitle="Résultat enregistré et rapports vérifiés de cette exécution." /><a [routerLink]="returnRoute" [queryParams]="returnContext">Retour au Workflow Center</a>
    <app-ui-state *ngIf="loading" kind="loading" title="Chargement de l’exécution persistée…" />
    <app-ui-message tone="danger" *ngIf="error">{{error}}</app-ui-message>
    <p *ngIf="trackingNotice" role="status">{{trackingNotice}}</p>
    <ng-container *ngIf="execution as e">
      <section class="glass-panel"><h2>Résultat Robot</h2><app-status-badge [status]="e.status" />
        <details><summary>Identifiants de l’exécution</summary><p>{{e.id}}</p><p>Version {{e.scenarioVersionId}} · Environnement {{e.environmentId}}</p></details>
        <p>En file {{e.queuedAt | frenchDate}}</p><p>Démarrée {{e.startedAt ? (e.startedAt | frenchDate) : '—'}} · Terminée {{e.finishedAt ? (e.finishedAt | frenchDate) : '—'}}</p>
        <p>Code de sortie : {{e.exitCode ?? '—'}}</p><p *ngIf="e.errorMessage" class="runner-diagnostic">{{ e.status === 'PASSED' ? 'Diagnostic serveur' : 'Message serveur' }} : {{e.errorMessage}}</p>
        <p *ngIf="e.replayedFromExecutionId">Rejeu explicite de {{e.replayedFromExecutionId}}</p>
      </section>
      <button type="button" class="secondary-button" (click)="refresh()" [disabled]="busy" eduPilotAction="TEST_EXECUTE">Actualiser depuis le serveur</button>
      <button type="button" class="secondary-button" *ngIf="e.status==='PASSED'||e.status==='FAILED'" (click)="replay()" [disabled]="busy" eduPilotAction="TEST_EXECUTE">Rejouer explicitement</button>
      <button type="button" class="secondary-button" *ngIf="replayAmbiguous" (click)="retryReplay()" [disabled]="busy" eduPilotAction="TEST_EXECUTE">Répéter explicitement ce rejeu avec la même clé</button>
      <h2>Rapports persistés</h2><p *ngIf="reportsLoading" role="status">Chargement des métadonnées…</p>
      <app-ui-message tone="danger" *ngIf="reportsError">{{reportsError}}</app-ui-message>
      <button *ngIf="reportsError" type="button" class="secondary-button" (click)="loadReports()" [disabled]="reportsLoading">Recharger les métadonnées des rapports</button>
      <ul><li *ngFor="let report of reports">
        {{label(report.reportType)}} — {{report.byteSize}} octets <details><summary>Empreinte du rapport</summary><code>SHA-256 {{report.sha256}}</code></details>
        <button *ngIf="downloadType(report.reportType) as type" type="button" class="secondary-button" (click)="download(report,type)" [disabled]="busy" eduPilotAction="TEST_RESULT_READ">Télécharger {{report.reportType}}</button>
      </li></ul><p *ngIf="!reports.length&&!reportsLoading&&!reportsError">Aucune métadonnée de rapport disponible.</p>
      <p>Les rapports HTML ne sont jamais affichés dans cette application. Chaque téléchargement est contrôlé contre la taille et l’empreinte persistées.</p>
      <a [routerLink]="['/execution-history']" [queryParams]="returnContext">Sélectionner deux exécutions pour les comparer</a>
    </ng-container>
  </section>`,
  styles: [`.execution-detail{display:grid;gap:16px}.glass-panel{padding:20px;background:var(--color-surface);border-radius:12px}button{margin:4px 8px 4px 0}.runner-diagnostic{color:var(--color-text-secondary);overflow-wrap:anywhere}.error{color:var(--color-status-danger-text)}a:focus-visible,button:focus-visible{outline:2px solid var(--color-accent-indigo);outline-offset:3px}`]
})
export class ExecutionDetailComponent implements OnInit, OnDestroy {
  private readonly route=inject(ActivatedRoute); private readonly context=inject(ProjectContextService);
  private readonly router=inject(Router);
  private readonly api=inject(VersionedRobotExecutionApiService); private readonly destroy$=new Subject<void>();
  private readonly projects=inject(TestProjectService);
  private readonly tracker=inject(ExecutionTrackingService);
  private tracking?:Subscription;
  private reportGeneration=0;
  private generation=0; private projectId=''; private executionId=''; private replayKey?:string; private requestedProjectId?:string;
  execution?:VersionedRobotExecution; reports:VersionedExecutionReport[]=[]; loading=true; reportsLoading=true; busy=false; error='';
  reportsError=''; trackingNotice='';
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
      this.tracking?.unsubscribe();
      const generation=++this.generation;this.reportGeneration++;this.execution=undefined;this.reports=[];this.error='';this.reportsError='';this.trackingNotice='';this.loading=true;this.reportsLoading=true;this.busy=false;this.replayKey=undefined;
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
    this.api.get(project,id).pipe(takeUntil(this.destroy$)).subscribe({
      next:value=>{if(generation!==this.generation||project!==this.context.project$.value?.id)return;
        if(value.id!==id||value.projectId!==project) {this.error='Les données retournées ne correspondent pas à cette exécution.';this.loading=false;this.reportsLoading=false;return;}
        this.execution=value;this.loading=false;this.loadReports();this.track(generation);},
      error:(e:unknown)=>{if(generation===this.generation){this.error=executionError(e);this.loading=false;this.reportsLoading=false;}}
    });
  }
  loadReports():void {
    if(!this.execution)return;
    const generation=this.generation,reportGeneration=++this.reportGeneration,id=this.executionId;
    this.reportsLoading=true;this.reportsError='';
    this.api.reports(this.projectId,id).pipe(takeUntil(this.destroy$)).subscribe({
      next:rows=>{if(generation!==this.generation||reportGeneration!==this.reportGeneration)return;
        this.reportsLoading=false;
        if(rows.some(r=>r.executionId!==id)){this.reportsError='Les métadonnées ne correspondent pas à cette exécution.';return;}
        this.reports=rows;},
      error:(e:unknown)=>{if(generation===this.generation&&reportGeneration===this.reportGeneration){this.reportsLoading=false;this.reportsError=`Métadonnées des rapports : ${executionError(e)}`;}}
    });
  }
  private track(generation:number):void {
    this.tracking?.unsubscribe();
    if(!this.execution||!executionIsActive(this.execution))return;
    this.trackingNotice='Suivi automatique en cours.';
    this.tracking=this.tracker.watch(this.execution).subscribe({
      next:value=>{if(generation!==this.generation)return;this.execution=value;
        if(!executionIsActive(value))this.loadReports();},
      error:(e:unknown)=>{if(generation===this.generation){this.trackingNotice='Suivi automatique arrêté. Utilisez l’actualisation manuelle après vérification.';this.error=executionError(e);}},
      complete:()=>{if(generation===this.generation)this.trackingNotice=this.execution&&executionIsActive(this.execution)
        ? 'Suivi automatique arrivé à sa limite. L’exécution peut continuer ; actualisez manuellement.' : 'État terminal reçu du serveur.';}
    });
  }
  refresh():void {if(this.busy||!this.projectId||!this.executionId)return;const generation=this.generation;this.busy=true;this.error='';
    this.tracking?.unsubscribe();this.trackingNotice='';
    this.api.refresh(this.projectId,this.executionId).pipe(takeUntil(this.destroy$)).subscribe({next:value=>{if(generation!==this.generation)return;this.busy=false;
      if(value.id!==this.executionId||value.projectId!==this.projectId||this.execution&&(value.scenarioVersionId!==this.execution.scenarioVersionId||value.environmentId!==this.execution.environmentId)){this.error='Le reçu de rafraîchissement est incohérent.';return;}this.execution=value;this.loadReports();this.track(generation);},error:(e:unknown)=>{if(generation===this.generation){this.busy=false;this.error=executionError(e);}}});
  }
  replay():void {if(this.busy||!this.execution||!['PASSED','FAILED'].includes(this.execution.status))return;
    if(!globalThis.confirm('Créer une nouvelle exécution depuis cette exécution ?'))return;
    this.replayKey=globalThis.crypto?.randomUUID?.()??`${Date.now()}-${Math.random().toString(16).slice(2)}`;this.submitReplay();
  }
  get replayAmbiguous():boolean{return !!this.replayKey&&!this.busy;}
  retryReplay():void {if(this.replayKey&&!this.busy)this.submitReplay();}
  private submitReplay():void {const generation=this.generation,key=this.replayKey;if(!key)return;this.busy=true;this.error='';
    this.api.replay(this.projectId,this.executionId,{idempotencyKey:key}).pipe(takeUntil(this.destroy$)).subscribe({next:value=>{if(generation!==this.generation)return;this.busy=false;
      if(value.replayedFromExecutionId!==this.executionId){this.error='Le reçu ne confirme pas le lien de rejeu attendu.';return;}this.replayKey=undefined;
      void this.router.navigate(['/execution-history',value.id],{queryParams:{projectId:this.projectId}});},error:(e:unknown)=>{if(generation===this.generation){this.busy=false;this.error=`Résultat du rejeu non confirmé : ${executionError(e)}`;}}});
  }
  downloadType(type:string):RobotReportType|undefined{return type==='REPORT_HTML'?'report.html':type==='LOG_HTML'?'log.html':type==='OUTPUT_XML'?'output.xml':undefined;}
  label(type:string):string{return type==='REPORT_HTML'?'report.html':type==='LOG_HTML'?'log.html':type==='OUTPUT_XML'?'output.xml':type;}
  async download(metadata:VersionedExecutionReport,type:RobotReportType):Promise<void>{
    if(this.busy||metadata.executionId!==this.executionId)return;const generation=this.generation;this.busy=true;this.error='';
    try{const blob=await firstValueFrom(this.api.getReport(this.projectId,this.executionId,type));
      await verifyReportBlob(blob,metadata);
      if(generation!==this.generation)return;
      const url=URL.createObjectURL(blob);const anchor=document.createElement('a');anchor.href=url;anchor.download=type;anchor.rel='noopener';anchor.click();setTimeout(()=>URL.revokeObjectURL(url),1000);
    }catch(e){if(generation===this.generation)this.error=e instanceof RobotWorkflowHttpError?executionError(e):e instanceof Error?`Téléchargement refusé : ${e.message}`:'Téléchargement du rapport refusé.';}finally{if(generation===this.generation)this.busy=false;}
  }
  ngOnDestroy():void{this.generation++;this.tracking?.unsubscribe();this.destroy$.next();this.destroy$.complete();}
}
