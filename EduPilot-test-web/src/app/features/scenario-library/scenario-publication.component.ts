import { SecurityActionDirective } from '../../shared/ui/security-action.directive';
import { UiMessageComponent } from '../../shared/ui/ui-message.component';
import { FrenchDatePipe } from '../../shared/ui/french-date.pipe';
import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, OnChanges, OnDestroy, Output, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { PersistedRobotScenario, PersistedRobotScenarioVersion } from '../../core/models/persisted-robot-scenario.models';
import { ScenarioVersionProvenance } from '../../core/models/scenario-provenance.models';
import { RobotScenarioWorkflowApiService } from '../../core/services/robot-scenario-workflow-api.service';
import { TestProjectService } from '../../core/services/test-project.service';
import { ScenarioVersionMutationGate } from './scenario-version-mutation-gate';
import { ScenarioPublicationSession } from './scenario-publication.state';

@Component({selector:'app-scenario-publication',standalone:true,imports: [SecurityActionDirective, CommonModule,UiMessageComponent,FrenchDatePipe,FormsModule],template:`
  @if(session;as s){
    <section class="glass-panel publication" [attr.aria-labelledby]="'publication-title-' + version.id + '-' + mode" [attr.aria-busy]="s.busy">
      <h3 [id]="'publication-title-' + version.id + '-' + mode">{{ mode === 'AUDITS' ? 'Audits persistés' : mode === 'PUBLICATION' ? 'Publication durable V11' : 'Audits et publication V11' }}</h3>
      <button type="button" class="secondary-button refresh-publication" [class.is-loading]="s.loading" (click)="s.refresh()" [disabled]="s.busy">Relire version, provenance, audits et opération</button>
      @if(s.loading){<p role="status">Lecture des données persistées…</p>}
      @if(s.pending){<p role="status">Demande de publication en cours…</p>}
      @if(s.notice){<p role="status">{{s.notice}}</p>}
      @if(s.message){<app-ui-message tone="danger">{{s.message}}</app-ui-message>}
      @if(s.loaded&&s.audits;as audits){
        @if(mode!=='PUBLICATION'){
        <h4 data-lifecycle-target="validation" tabindex="-1">Validations métier enregistrées</h4>
        <p>Ces audits concernent leurs empreintes enregistrées. Ils ne prouvent ni l’approbation du contenu courant, ni une certification V4 actuelle.</p>
        @if(!audits.businessValidations.length){<p>Aucun audit de validation métier enregistré.</p>}
        <ol class="persisted-validations">@for(v of audits.businessValidations;track v.id){<li>{{v.id}} · {{v.validatedAt | frenchDate}} · {{v.actor.id}} ({{v.actor.origin}})<p>Contenu : {{v.contentHash}}</p></li>}</ol>
        <h4 data-lifecycle-target="preparation" tabindex="-1">Préparation source enregistrée</h4>
        @if(audits.sourcePreparation;as p){
          <p class="persisted-preparation">Validation liée : {{p.validationId}} · {{p.preparedAt | frenchDate}}</p>
          <p>Contenu : {{p.contentHash}} · SHA-256 source : {{p.sourceSha256}} · {{p.sourceBytes}} octets · Générateur {{p.generatorVersion}}</p>
          <p>Empreinte de certification archivée : {{p.certificationHash}}</p>
        }@else{<p>Aucun audit de préparation source enregistré.</p>}
        }
        @if(mode!=='AUDITS'){
        <h4 data-lifecycle-target="publication" tabindex="-1">Opération durable V11</h4>
        @if(s.operation;as op){<p class="operation-state">{{op.state}}</p><p>Réservation : {{op.reservation.id}} · Artefact : {{op.reservation.fileName}}</p>
          <p>SHA-256 réservé : {{op.reservation.sourceSha256}} · {{op.reservation.sourceBytes}} octets</p>
          <details><summary>Consulter l’opération et ses empreintes</summary><pre>{{op | json}}</pre></details>
        }@else{<p>Aucune opération V11 existante (404 PUBLICATION_OPERATION_NOT_FOUND).</p>}
        @if(s.published){<p role="status" class="published-confirmed">Version effectivement PUBLISHED, confirmée par la version et l’opération serveur.</p>}
        @else{<p>Version lue : {{s.version.publicationStatus}}. Une source préparée ou un artefact réservé ne vaut pas publication.</p>}
        @if(s.version.publicationStatus==='DRAFT'&&audits.sourcePreparation&&scenario.status==='ACTIVE'){
          <p>Le serveur recontrôle permissions, contenu, intégrité et V4 à chaque demande. Une opération inachevée ne garantit pas une reprise autorisée.</p>
          <label><input type="checkbox" name="publicationConfirmation" [(ngModel)]="s.confirmed" [disabled]="s.busy||s.blockedByServer"> Je confirme demander explicitement la publication de cette version.</label>
          <button type="button" class="primary-button publish-version" [class.is-loading]="s.pending" (click)="publish()" [disabled]="!s.canRequest" eduPilotAction="SCENARIO_PUBLISH" [securityProject]="scenario.projectId">{{s.operation?'Demander la reprise de publication':'Demander la publication'}}</button>
        }
        }
      }
    </section>
  }`,styles:[`:host{display:block}.publication{padding:22px}p,li{overflow-wrap:anywhere}button{margin:10px 10px 10px 0}label{display:block}pre{max-height:360px;overflow:auto;white-space:pre-wrap}.error{color:var(--color-status-danger-text)}button:focus-visible,summary:focus-visible{outline:2px solid #111;outline-offset:3px}input:focus-visible{outline:2px solid var(--color-accent-indigo);outline-offset:3px}`]})
export class ScenarioPublicationComponent implements OnChanges,OnDestroy {
  @Input({required:true}) scenario!:PersistedRobotScenario;
  @Input({required:true}) version!:PersistedRobotScenarioVersion;
  @Input({required:true}) provenance!:ScenarioVersionProvenance;
  @Input() mode:'ALL'|'AUDITS'|'PUBLICATION'='ALL';
  @Input() sharedSession?:ScenarioPublicationSession;
  @Output() sessionReady=new EventEmitter<ScenarioPublicationSession>();
  @Output() versionRead=new EventEmitter<PersistedRobotScenarioVersion>();
  private readonly api=inject(RobotScenarioWorkflowApiService);
  private readonly projects=inject(TestProjectService);
  private readonly gate=inject(ScenarioVersionMutationGate);
  session?:ScenarioPublicationSession;
  private ownedSession?:ScenarioPublicationSession;
  ngOnChanges():void{
    if(this.sharedSession){this.ownedSession?.dispose();this.ownedSession=undefined;this.session=this.sharedSession;return;}
    this.ownedSession?.dispose();this.ownedSession=undefined;this.session=undefined;
    if(this.provenance.kind!=='DETERMINISTIC')return;
    this.session=new ScenarioPublicationSession(this.api,this.scenario,this.version,this.provenance,this.gate,v=>{
      if(JSON.stringify(v)!==JSON.stringify(this.version))this.versionRead.emit(v);
    });this.ownedSession=this.session;this.sessionReady.emit(this.session);this.session.load(true);
  }
  publish():void{this.session?.publish();}
  ngOnDestroy():void{this.ownedSession?.dispose();}
}
