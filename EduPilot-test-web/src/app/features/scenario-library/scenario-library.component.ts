import { SecurityActionDirective } from '../../shared/ui/security-action.directive';
import { CommonModule } from '@angular/common';
import { Component, OnDestroy, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Subject, takeUntil } from 'rxjs';
import { ProjectRobotCatalog, RobotKeywordAdmin } from '../../core/models/robot-catalog.models';
import { PersistedRobotScenario, PersistedRobotScenarioVersion, PersistedRobotScenarioVersionSummary, ScenarioDraft, draftFromVersion } from '../../core/models/persisted-robot-scenario.models';
import { ProjectContextService } from '../../core/services/project-context.service';
import { ProjectRobotCatalogService } from '../../core/services/project-robot-catalog.service';
import { PersistedRobotScenarioError, PersistedRobotScenarioService } from '../../core/services/persisted-robot-scenario.service';
import { PageHeaderComponent } from '../../shared/ui/page-header.component';
import { ScenarioVersionProvenance } from '../../core/models/scenario-provenance.models';
import { RobotScenarioWorkflowApiService } from '../../core/services/robot-scenario-workflow-api.service';
import { versionReadError } from './scenario-version.component';

@Component({
  selector: 'app-scenario-library', standalone: true, imports: [SecurityActionDirective, CommonModule, FormsModule, RouterLink, PageHeaderComponent],
  template: `
  <app-page-header eyebrow="Patrimoine de tests" title="Scénarios versionnés" subtitle="Consultez l’historique et préparez localement une nouvelle version."></app-page-header>
  <p class="notice">Les mutations sont volontairement désactivées tant que l’authentification métier n’est pas disponible. Aucun jeton administrateur n’est utilisé par cette page.</p>
  <p class="error" *ngIf="error">{{ error }}</p>
  <section class="grid" *ngIf="project; else noProject"><aside class="panel"><h3>Scénarios</h3>
    <button *ngFor="let item of scenarios" type="button" (click)="select(item)" [class.selected]="item.id===selected?.id">{{ item.businessName }} <small>{{ item.status }}</small></button>
    <p *ngIf="!scenarios.length && !loading">Aucun scénario persistant pour ce projet.</p></aside>
    <section class="panel" *ngIf="selected"><h3>{{ selected.businessName }}</h3><p>Versions</p>
      <div *ngFor="let v of versions"><button type="button" (click)="selectVersion(v)" [class.selected]="v.id===selectedVersion?.id">V{{v.versionNumber}} — {{v.publicationStatus}}</button>
        <a [routerLink]="['/scenario-library', selected.id, 'versions', v.id]" [queryParams]="{projectId: project.id}">Consulter la version V{{v.versionNumber}}</a></div>
      <article *ngIf="selectedVersion"><h4>Version {{ selectedVersion.versionNumber }}</h4><p>{{ selectedVersion.businessDescription }}</p>
        <pre>{{ selectedVersion.robotSource }}</pre>
        <p>Provenance : {{ provenance?.kind === 'HISTORICAL' ? 'Historique' : provenance?.kind === 'DETERMINISTIC' ? 'Déterministe' : 'Inconnue ou indisponible' }}.</p>
        <button type="button" eduPilotAction="SCENARIO_UPDATE" [securityProject]="project?.id" (click)="startDraft()" [disabled]="!canEditHistorical">Créer une nouvelle version</button>
      </article>
      <form *ngIf="draft" (ngSubmit)="prepareDraft()"><h4>Brouillon local depuis V{{ selectedVersion?.versionNumber }}</h4>
        <label>Description <textarea name="description" maxlength="4000" [(ngModel)]="draft.businessDescription"></textarea></label>
        <div *ngFor="let step of draft.steps; let i=index" class="step"><select [name]="'keyword'+i" [(ngModel)]="step.keyword" (ngModelChange)="changeKeyword(i)"><option *ngFor="let keyword of keywords" [value]="keyword.name">{{keyword.name}}</option></select>
          <input *ngFor="let argument of step.arguments; let j=index" [name]="'argument'+i+'-'+j" [(ngModel)]="step.arguments[j]" [maxlength]="argumentLimit(step.keyword,j)" placeholder="Argument">
          <button type="button" (click)="removeStep(i)">Retirer</button></div>
        <button type="button" (click)="addStep()" [disabled]="!keywords.length">Ajouter une étape</button>
        <button type="submit" [disabled]="!validDraft">Préparer la requête DRAFT</button>
        <p *ngIf="draftMessage">{{draftMessage}}</p>
      </form>
    </section></section>
  <ng-template #noProject><p class="notice">Sélectionnez un projet actif.</p></ng-template>`,
  styles: [`.grid{display:grid;grid-template-columns:minmax(220px,1fr) 3fr;gap:16px}.panel{padding:18px;border:1px solid var(--color-border-separator);border-radius:12px}.panel button{display:block;width:100%;margin:6px 0;text-align:left}.selected{outline:2px solid var(--color-accent-indigo)}.notice{padding:12px;background:var(--color-status-warning-bg);color:var(--color-status-warning-text)}.error{color:var(--color-status-danger-text)}pre{max-height:280px;overflow:auto;white-space:pre-wrap}textarea{display:block;width:100%;min-height:90px}.step{display:flex;gap:6px;margin:8px 0;flex-wrap:wrap}@media(max-width:800px){.grid{grid-template-columns:1fr}}`]
})
export class ScenarioLibraryComponent implements OnDestroy {
  private readonly context = inject(ProjectContextService); private readonly api = inject(PersistedRobotScenarioService);
  private readonly catalogs = inject(ProjectRobotCatalogService); private readonly destroy$ = new Subject<void>();
  private readonly workflow = inject(RobotScenarioWorkflowApiService);
  private readonly projectChanged$ = new Subject<void>(); private readonly selectionChanged$ = new Subject<void>(); private readonly versionChanged$ = new Subject<void>();
  project = this.context.project$.value; scenarios: PersistedRobotScenario[] = []; versions: PersistedRobotScenarioVersionSummary[] = [];
  selected?: PersistedRobotScenario; selectedVersion?: PersistedRobotScenarioVersion; catalog?: ProjectRobotCatalog; draft?: ScenarioDraft;
  provenance?: ScenarioVersionProvenance;
  error = ''; draftMessage = ''; loading = false;
  constructor() { this.context.project$.pipe(takeUntil(this.destroy$)).subscribe(p => {
    this.projectChanged$.next(); this.selectionChanged$.next(); this.versionChanged$.next(); this.project=p; this.reset(); if (p?.active) this.load();
  }); }
  get canEditHistorical(): boolean { return this.provenance?.kind === 'HISTORICAL' && !!this.selectedVersion && this.selectedVersion.publicationStatus === 'PUBLISHED'
    && this.provenance.versionId === this.selectedVersion.id && this.provenance.scenarioId === this.selected?.id && this.provenance.projectId === this.project?.id; }
  get keywords(): RobotKeywordAdmin[] { return this.catalog?.keywords.filter(k => k.active) ?? []; }
  get validDraft(): boolean { return this.canEditHistorical && !!this.draft && this.draft.businessDescription.trim().length > 0 && this.draft.businessDescription.length <= 4000 && this.draft.steps.length > 0 && this.draft.steps.every(s => this.stepValid(s.keyword,s.arguments)); }
  load(): void { if (!this.project) return; this.loading=true;
    this.api.list(this.project.id).pipe(takeUntil(this.projectChanged$), takeUntil(this.destroy$)).subscribe({next:s=>{this.scenarios=s;this.loading=false;},error:e=>this.fail(e)});
    this.catalogs.getCatalog(this.project.id).pipe(takeUntil(this.projectChanged$), takeUntil(this.destroy$)).subscribe({next:c=>this.catalog=c,error:e=>this.fail(e)});
  }
  select(s: PersistedRobotScenario): void { if(!this.project || s.projectId !== this.project.id)return;
    this.selectionChanged$.next(); this.versionChanged$.next(); this.selected=s;this.versions=[];this.selectedVersion=undefined;this.draft=undefined;this.provenance=undefined;this.error='';
    this.api.versions(this.project.id,s.id).pipe(takeUntil(this.selectionChanged$),takeUntil(this.projectChanged$),takeUntil(this.destroy$)).subscribe({next:v=>this.versions=v,error:e=>this.fail(e)});
  }
  selectVersion(v: PersistedRobotScenarioVersionSummary): void { if(!this.project||!this.selected)return;
    this.versionChanged$.next();this.selectedVersion=undefined;this.provenance=undefined;this.draft=undefined;this.error='';
    const project=this.project.id, scenario=this.selected.id;
    this.api.version(project,scenario,v.id).pipe(takeUntil(this.versionChanged$),takeUntil(this.projectChanged$),takeUntil(this.destroy$)).subscribe({next:x=>{
      if(x.id!==v.id||x.projectId!==project||x.scenarioId!==scenario){this.error='La version reçue ne correspond pas au contexte.';return;} this.selectedVersion=x;
    },error:e=>this.fail(e)});
    this.workflow.getProvenance(project,scenario,v.id).pipe(takeUntil(this.versionChanged$),takeUntil(this.projectChanged$),takeUntil(this.destroy$)).subscribe({next:p=>this.provenance=p,error:e=>{this.provenance=undefined;this.error=versionReadError(e);}});
  }
  startDraft(): void { if(!this.canEditHistorical||!this.selectedVersion)return; try { this.draft=draftFromVersion(this.selectedVersion);this.draftMessage='Brouillon local prêt : aucune requête POST ne sera envoyée.'; } catch(e){this.error=e instanceof Error?e.message:'Version illisible.';} }
  addStep(): void { const keyword=this.keywords[0];if(!keyword||!this.draft)return;this.draft.steps.push({keyword:keyword.name,arguments:keyword.arguments.map(()=> '')}); }
  removeStep(i:number):void{this.draft?.steps.splice(i,1);}
  changeKeyword(i:number):void{if(!this.draft)return;const k=this.keywords.find(x=>x.name===this.draft!.steps[i].keyword);this.draft.steps[i].arguments=k?.arguments.map(()=> '')??[];}
  argumentLimit(keyword:string,index:number):number{return this.keywords.find(k=>k.name===keyword)?.arguments[index]?.maxLength??200;}
  prepareDraft():void{if(!this.validDraft||!this.draft||!this.selectedVersion)return; if(this.selectedVersion.catalogConfigurationVersion!==this.catalog?.configurationVersion){this.error='Le catalogue a changé : rechargez une version avant de préparer un brouillon.';return;} this.draftMessage='Requête DRAFT validée localement, mais non envoyée sans authentification métier.';}
  private stepValid(keyword:string,args:string[]):boolean{const k=this.keywords.find(x=>x.name===keyword);return !!k&&args.length===k.arguments.length&&args.every((a,i)=>a.trim().length>0&&a.length<=k.arguments[i].maxLength&&(k.arguments[i].type!=='ROUTE'||k.arguments[i].allowedValues.includes(a)));}
  private reset():void{this.scenarios=[];this.versions=[];this.selected=undefined;this.selectedVersion=undefined;this.draft=undefined;this.provenance=undefined;this.catalog=undefined;this.loading=false;this.error='';this.draftMessage='';}
  private fail(e:unknown):void{this.loading=false;this.error=e instanceof PersistedRobotScenarioError&&e.status===404?'La persistance V5 n’est pas encore disponible sur cet environnement.':e instanceof Error?e.message:'Chargement impossible.';}
  ngOnDestroy():void{this.destroy$.next();this.destroy$.complete();}
}
