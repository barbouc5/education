import { SecurityContextService } from '../../core/services/security-context.service';
import { SecurityActionDirective } from '../../shared/ui/security-action.directive';
import { DeleteIconComponent } from '../../shared/ui/delete-icon.component';
import { UiNotificationService } from '../../shared/ui/ui-notification.service';
import { UiStateComponent } from '../../shared/ui/ui-state.component';
import { UiMessageComponent } from '../../shared/ui/ui-message.component';
import { StatusBadgeComponent } from '../../shared/ui/status-badge.component';
import { FrenchDatePipe } from '../../shared/ui/french-date.pipe';
import { CommonModule } from '@angular/common';
import { Component, DestroyRef, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { EMPTY, Observable, forkJoin, switchMap, tap, catchError, finalize, of } from 'rxjs';

import {
  CatalogValidation, CatalogValidationIssue, ProjectRobotCatalog, RobotCatalogEligibility, RobotKeywordAdmin,
  LocalCatalogPreparationResponse, RobotKeywordArgumentAdmin, RobotKeywordPayload, RobotResourceAdmin, catalogMetrics,
  invalidRoutes, normalizeArguments
} from '../../core/models/robot-catalog.models';
import { TestProject } from '../../core/models/project.models';
import { ProjectContextService } from '../../core/services/project-context.service';
import { ProjectRobotCatalogService, RobotCatalogApiError } from '../../core/services/project-robot-catalog.service';
import { PageHeaderComponent } from '../../shared/ui/page-header.component';

type Tab = 'overview' | 'keywords' | 'resources' | 'profile';
type KeywordDraft = Omit<RobotKeywordAdmin, 'id' | 'normalizedName'> & { id?: string };

@Component({
  selector: 'app-robot-catalog', standalone: true,
  imports: [SecurityActionDirective, DeleteIconComponent, CommonModule, FormsModule, PageHeaderComponent, UiStateComponent, UiMessageComponent, StatusBadgeComponent, FrenchDatePipe],
  template: `
    <app-page-header [compact]="true" eyebrow="Catalogues Robot" title="Bibliothèque des mots-clés"
      subtitle="Consultez les capacités disponibles pour concevoir et exécuter vos scénarios de test."></app-page-header>

    <section class="project-picker glass-panel">
      <label for="catalog-project">Projet</label>
      <select id="catalog-project" [ngModel]="project?.id ?? ''" [ngModelOptions]="{standalone: true}" (ngModelChange)="changeProject($event)">
        <option value="">Sélectionner un projet</option>
        <option *ngFor="let option of projects" [value]="option.id">{{ option.name }}{{ option.active ? '' : ' · inactif' }}</option>
      </select>
    </section>

    <section class="glass-panel notice" *ngIf="!project">
      Sélectionnez un projet pour consulter son catalogue.
    </section>
    <ng-container *ngIf="project">
      <section class="catalog-dashboard" *ngIf="catalog; else catalogPending" aria-label="Synthèse des capacités">
        <div class="glass-panel metric" *ngIf="generationState === 'EXECUTABLE'"><strong>{{metrics.activeKeywords}}</strong><span>Mots-clés certifiés</span><small>Admissibilité V4 courante</small></div>
        <div class="glass-panel metric" *ngIf="validationIsCurrent"><strong>{{issues.length}}</strong><span>Éléments à examiner</span><small>Erreurs et avertissements de validation</small></div>
        <div class="catalog-status"><app-status-badge [status]="catalog.state" /><span>Configuration V{{catalog.configurationVersion}}</span><app-delete-icon *ngIf="catalog.profile" [target]="{projectId: catalog.projectId, type: 'CATALOG'}" projectName="Configuration Robot" actionLabel="Supprimer cette configuration locale" [revision]="catalog.configurationVersion" (deleted)="reload()" /><strong [class]="generationState === 'EXECUTABLE' ? 'ok' : 'warning'">{{generationState}}</strong></div>
      </section>
      <ng-template #catalogPending><app-ui-state *ngIf="loading" kind="loading" title="Chargement du catalogue…" /><app-ui-message *ngIf="!loading && message" tone="danger">{{message}}</app-ui-message></ng-template>

      <ng-container *ngIf="catalog">
        <p class="error" role="alert" *ngIf="message">{{ message }} <button *ngIf="conflict" class="secondary-button" (click)="reload()">Recharger</button></p>
        <nav class="catalog-tabs" aria-label="Catalogues disponibles">
          <button type="button" [class.active]="catalogView === 'certified'" [attr.aria-pressed]="catalogView === 'certified'" (click)="catalogView = 'certified'">Capacités certifiées</button>
          <button type="button" [class.active]="catalogView === 'knowledge'" [attr.aria-pressed]="catalogView === 'knowledge'" (click)="catalogView = 'knowledge'">Connaissances Robot</button>
        </nav>
        <label class="quick-search ui-field">Rechercher un mot-clé
          <input type="search" name="catalogSearch" [(ngModel)]="search" placeholder="Nom ou description métier" [disabled]="catalogView === 'knowledge'">
        </label>
        <ng-container *ngIf="catalogView === 'certified'">
          <p class="catalog-guidance">Capacités configurées du catalogue EduPilot V4. Seule une capacité active d’un catalogue admissible peut être utilisée à l’exécution ; les contrôles serveur restent requis.</p>
          <details class="workflow-disclosure catalog-filters"><summary><span class="disclosure-title">Filtres avancés</span><span class="disclosure-summary">{{filterSummary}}</span></summary>
            <div class="disclosure-content ui-filters">
              <label class="ui-field">État dans le catalogue<select name="keywordStatus" [(ngModel)]="statusFilter"><option value="all">Tous les états</option><option value="active">Actifs</option><option value="inactive">Inactifs</option></select></label>
              <label class="ui-field">Ressource associée<select name="resourceFilter" [(ngModel)]="resourceFilter"><option value="">Toutes les ressources</option><option *ngFor="let resource of resources" [value]="resource.id">{{resource.displayName}}</option></select></label>
              <button type="button" class="secondary-button" (click)="resetFilters()">Réinitialiser les filtres</button>
            </div>
          </details>
          <div class="heading"><p>{{filteredKeywords.length}} capacité(s) affichée(s) sur {{catalog.keywords.length}}</p><button type="button" class="secondary-button" eduPilotAction="CATALOG_MANAGE" [securityProject]="project?.id" (click)="newKeyword()">Nouveau mot-clé</button></div>
          <div class="catalog-workspace" [class.has-selection]="!!selectedKeyword">
            <section class="capability-list" aria-label="Capacités du catalogue">
              <article class="capability-item" *ngFor="let keyword of filteredKeywords; trackBy: trackKeyword">
              <button type="button" class="capability-card" (click)="selectKeyword(keyword)" [class.selected]="selectedKeyword?.id === keyword.id" [attr.aria-pressed]="selectedKeyword?.id === keyword.id" [attr.aria-controls]="selectedKeyword?.id === keyword.id ? 'capability-details' : null">
                <strong>{{keyword.name}}</strong><span class="capability-description">{{keyword.businessDescription || 'Description métier non renseignée.'}}</span>
                <app-status-badge [status]="keywordStatus(keyword)" /><small *ngIf="keyword.arguments.length">Paramètres : {{argumentNames(keyword)}}</small>
              </button>
              <app-delete-icon [target]="{projectId: catalog.projectId, type: 'KEYWORD', itemId: keyword.id}" [projectName]="keyword.name" actionLabel="Supprimer ce mot-clé" [revision]="catalog.configurationVersion" (deleted)="reload()" />
              </article>
              <app-ui-state *ngIf="!filteredKeywords.length" [title]="catalog.keywords.length ? 'Aucune capacité pour cette recherche' : 'Aucun mot-clé configuré'">Adaptez la recherche ou les filtres.</app-ui-state>
            </section>
            <aside id="capability-details" class="glass-panel capability-detail" *ngIf="selectedKeyword as keyword" aria-labelledby="capability-title">
              <div class="heading"><h2 id="capability-title">{{keyword.name}}</h2><button type="button" class="ghost-button" (click)="selectedKeyword = undefined">Fermer les détails</button></div>
              <h3>Présentation</h3><p>{{keyword.businessDescription || 'Description métier non renseignée.'}}</p>
              <p>Catégorie et exemples d’utilisation : non fournis par l’API actuelle.</p>
              <h3>Paramètres</h3><ul><li *ngFor="let argument of keyword.arguments"><strong>{{argument.name}}</strong> · {{argument.required ? 'obligatoire' : 'facultatif'}}<span *ngIf="argument.allowedValues.length"> · Valeurs autorisées : {{argument.allowedValues.join(', ')}}</span><app-delete-icon *ngIf="argument.id" [target]="{projectId: catalog.projectId, type: 'ARGUMENT', parentId: keyword.id, itemId: argument.id}" [projectName]="argument.name" actionLabel="Supprimer cet argument" [revision]="catalog.configurationVersion" (deleted)="reload()" /></li></ul>
              <p *ngIf="!keyword.arguments.length">Aucun argument déclaré.</p>
              <h3>Certification</h3><app-status-badge [status]="keywordStatus(keyword)" />
              <p>Configuration V{{catalog.configurationVersion}} · Profil {{catalog.profile?.catalogVersion || 'non renseigné'}}</p>
              <p>Vérification physique de la ressource : {{(selectedResource?.physicalVerifiedAt | frenchDate) || 'date non disponible'}}.</p>
              <p>Responsable et attestation détaillée : non exposés par cette API. L’admissibilité V4 courante du catalogue reste déterminante.</p>
              <div class="ui-toolbar"><button type="button" class="secondary-button" eduPilotAction="CATALOG_MANAGE" [securityProject]="project?.id" (click)="editKeyword(keyword)">Modifier</button><button type="button" class="secondary-button" [disabled]="busy" eduPilotAction="CATALOG_MANAGE" [securityProject]="project?.id" (click)="setKeywordStatus(keyword, !keyword.active)">{{keyword.active ? 'Désactiver' : 'Activer'}}</button></div>
              <details class="workflow-disclosure"><summary>Détails techniques</summary><div class="disclosure-content"><p>Ressource : {{resourceName(keyword.resourceId)}} · Ordre : {{keyword.displayOrder}}</p><h4>Définition et arguments</h4>
<pre>{{keyword | json}}</pre><h4>Ressource et empreinte disponibles</h4><pre>{{selectedResource | json}}</pre><h4>Diagnostic V4</h4><pre>{{eligibility | json}}</pre></div></details>
            </aside>
          </div>
        </ng-container>
        <section *ngIf="catalogView === 'knowledge'" class="glass-panel panel knowledge-panel" aria-labelledby="knowledge-title">
          <h2 id="knowledge-title">Connaissances Robot</h2>
          <app-ui-state title="Catalogue de connaissances non disponible">Aucune API de consultation de connaissances Robot non certifiées n’est exposée dans cette version de l’application.</app-ui-state>
          <p>Les connaissances non certifiées ne sont pas exécutables. La recherche et la proposition pour certification ne sont pas disponibles ici.</p>
          <details class="workflow-disclosure"><summary>Disponibilité des modes de recherche</summary><p>CERTIFIED_ONLY, KNOWLEDGE_ONLY et HYBRID ne sont pas implémentés dans les contrats actuels. Un mode de recherche ne constitue jamais une certification.</p></details>
        </section>
        <details class="workflow-disclosure catalog-administration" [open]="adminOpen" (toggle)="adminOpen = $any($event.target).open">
          <summary><span class="disclosure-title">Administration et traçabilité V4</span><span class="disclosure-summary">Validation, activation, ressources, profil et édition des mots-clés</span></summary>
          <div class="disclosure-content">
        <nav class="tabs" aria-label="Sections du catalogue">
          <button *ngFor="let item of tabs" [class.active]="tab === item.id" [attr.aria-pressed]="tab === item.id" (click)="tab = item.id">{{ item.label }}</button>
        </nav>

        <section class="glass-panel panel" *ngIf="tab === 'overview'">
          <div class="metrics" *ngIf="validationIsCurrent"><div><strong>{{ metrics.activeKeywords }}</strong><span>Mots-clés actifs</span></div><div><strong>{{ metrics.associatedResources }}</strong><span>Ressources associées</span></div><div><strong>{{ metrics.arguments }}</strong><span>Arguments</span></div><div><strong>{{ metrics.errors }}</strong><span>Erreurs bloquantes</span></div><div><strong>{{ metrics.warnings }}</strong><span>Avertissements</span></div></div>
          <div class="status-grid"><p><b>Configuration logique :</b> {{ validationIsCurrent ? (validation?.valid ? 'valide' : 'à corriger') : 'non vérifiée' }}</p><p><b>Activé :</b> {{ catalog.state === 'ACTIVE' ? 'oui' : 'non' }}</p><p><b>Préparation technique V4 :</b> {{ generationState === 'EXECUTABLE' ? 'admissible' : 'non admissible ou non vérifiée' }}</p></div>
          <p class="notice" aria-live="polite" data-testid="design-eligibility">
            <ng-container *ngIf="designEligibility; else designUnknown"><code>{{ designEligibility.status }}</code> — {{ designEligibility.message }}</ng-container>
            <ng-template #designUnknown>Admissibilité de conception non vérifiée.</ng-template>
          </p>
          <p>La validation logique autorise la conception sans Runner. La préparation technique, la publication et l’exécution exigent une certification V4 courante.</p>
          <p class="notice" aria-live="polite" data-testid="catalog-eligibility">
            <ng-container *ngIf="eligibility; else eligibilityUnknown"><code>{{ eligibility.status }}</code> — {{ eligibility.status === 'CATALOG_CERTIFICATION_EXPIRED' ? 'Certification physique expirée' : eligibility.message }}</ng-container>
            <ng-template #eligibilityUnknown>Admissibilité V4 non vérifiée : le diagnostic est indisponible ou ne correspond pas à la version affichée.</ng-template>
          </p>
          <button class="secondary-button" [disabled]="busy" (click)="reload()">Actualiser l’admissibilité V4</button>
          <p class="warning">Une validation logique ne constitue pas une certification physique des ressources.</p>
          <div class="actions"><button class="primary-button" [disabled]="busy" eduPilotAction="CATALOG_MANAGE" [securityProject]="project?.id" (click)="validateCatalog()">Valider le catalogue</button><button class="secondary-button" [disabled]="busy" eduPilotAction="CATALOG_MANAGE" [securityProject]="project?.id" (click)="activateCatalog()">Activer</button><button class="secondary-button" [disabled]="busy || catalog.state !== 'ACTIVE'" eduPilotAction="CATALOG_MANAGE" [securityProject]="project?.id" (click)="deactivateCatalog()">Désactiver</button></div>
          <section *ngIf="canPrepareLocal" class="local-preparation" aria-labelledby="local-preparation-title">
            <h3 id="local-preparation-title">Préparation E2E locale</h3>
            <p>Vérifie la configuration et réutilise une attestation V4 valide. Un catalogue absent est initialisé depuis la définition standard. Si une certification est nécessaire, elle est demandée au Runner pour ce projet. Une configuration existante est conservée.</p>
            <button class="primary-button" [disabled]="busy" eduPilotAction="CATALOG_MANAGE" [securityProject]="project?.id" (click)="prepareLocalCatalog()">{{ busy && localPreparationRunning ? 'Préparation en cours…' : 'Préparer le catalogue local' }}</button>
            <div *ngIf="localPreparation" class="local-result" [attr.data-state]="localPreparation.status" aria-live="polite">
              <p><strong>{{ localPreparation.status === 'READY' ? (localPreparation.alreadyReady ? 'Catalogue déjà prêt' : 'Catalogue prêt') : 'Préparation bloquée' }}</strong>
                · configuration V{{ localPreparation.configurationVersion }}</p>
              <ol><li *ngFor="let step of localPreparation.steps"><strong>{{ step.name }} — {{ step.status }}</strong>: {{ step.message }}</li></ol>
              <ul *ngIf="localPreparation.status === 'READY'"><li *ngFor="let resource of localPreparation.catalog.resources" [hidden]="!resource.associated || !resource.associationActive || !resource.registryActive">
                {{ resource.relativePath }} · SHA-256 {{ resource.sha256 || 'absente' }} · preuve physique {{ (resource.physicalVerifiedAt | frenchDate) || 'absente' }}
              </li></ul>
              <p *ngIf="localPreparation.blockedCode" class="error"><code>{{ localPreparation.blockedCode }}</code> — {{ preparationBlockedMessage }}</p>
              <p *ngIf="localPreparation.status === 'BLOCKED' && localPreparation.validation?.errors?.length" class="error">Erreurs logiques : {{ localPreparation.validation.errors.length }}. Consultez le rapport de validation ci-dessous.</p>
            </div>
          </section>
          <details class="workflow-disclosure"><summary>Métadonnées du catalogue et du projet</summary><pre>{{catalog | json}}</pre><pre>{{project | json}}</pre></details>
          <h3>Rapport de validation</h3>
          <p *ngIf="validation?.unverifiedChecks?.length" class="warning">Contrôles non effectués par la validation logique : {{ validation?.unverifiedChecks?.join(', ') }}. Leur réussite est établie séparément par l’attestation signée du Runner et les preuves persistées des ressources.</p>
          <ul class="issues"><li *ngFor="let issue of issues" [class.warning]="issue.severity === 'WARNING'"><b>{{ issue.code }}</b> — {{ issue.path }} : {{ issue.message }}</li><li *ngIf="!issues.length && validationIsCurrent">Aucune erreur ni avertissement.</li><li *ngIf="!validationIsCurrent">Rapport logique non disponible ou ne correspondant pas à cette configuration.</li></ul>
        </section>

        <section class="glass-panel panel" *ngIf="tab === 'keywords'">
          <div class="heading"><h3>Mots-clés</h3><button class="secondary-button" eduPilotAction="CATALOG_MANAGE" [securityProject]="project?.id" (click)="newKeyword()">Nouveau mot-clé</button></div>
          <form eduPilotAction="CATALOG_MANAGE" [securityProject]="project?.id" class="editor" *ngIf="keywordDraft" (ngSubmit)="saveKeyword()">
            <h3>{{ keywordDraft.id ? 'Modifier le mot-clé' : 'Créer un mot-clé' }}</h3>
            <div class="form-grid"><label>Nom<input name="keywordName" required maxlength="120" [(ngModel)]="keywordDraft.name"></label><label>Ressource approuvée<select name="keywordResource" required [(ngModel)]="keywordDraft.resourceId"><option value="">Sélectionner</option><option *ngFor="let resource of activeAssociatedResources" [value]="resource.id">{{ resource.displayName }}</option></select></label><label>Ordre<input name="keywordOrder" type="number" min="0" required [(ngModel)]="keywordDraft.displayOrder"></label><label class="check"><input name="keywordActive" type="checkbox" [(ngModel)]="keywordDraft.active"> Actif</label><label class="wide">Description métier<textarea name="keywordDescription" maxlength="1000" [(ngModel)]="keywordDraft.businessDescription"></textarea></label></div>
            <div class="heading"><h4>Arguments</h4><button type="button" class="secondary-button" (click)="addArgument()">Ajouter un argument</button></div>
            <div class="argument" *ngFor="let argument of keywordDraft.arguments; let index = index"><strong>{{ index + 1 }}</strong><label>Nom<input [name]="'argumentName' + index" required maxlength="80" [(ngModel)]="argument.name"></label><label>Type<select [name]="'argumentType' + index" [(ngModel)]="argument.type" (ngModelChange)="argumentTypeChanged(argument)"><option value="TEXT">TEXT</option><option value="ROUTE">ROUTE</option></select></label><label>Longueur max.<input [name]="'argumentLength' + index" type="number" min="1" max="200" [(ngModel)]="argument.maxLength"></label><label *ngIf="argument.type === 'ROUTE'">Routes autorisées<textarea [name]="'argumentRoutes' + index" [ngModel]="argument.allowedValues.join('\n')" (ngModelChange)="setRoutes(argument, $event)" placeholder="/cours\n/eleves"></textarea></label><div class="argument-buttons"><button type="button" class="secondary-button" aria-label="Déplacer cet argument vers le haut" (click)="moveArgument(index, -1)" [disabled]="index === 0">↑</button><button type="button" class="secondary-button" aria-label="Déplacer cet argument vers le bas" (click)="moveArgument(index, 1)" [disabled]="index === keywordDraft.arguments.length - 1">↓</button><button type="button" (click)="removeArgument(index)">Retirer</button></div></div>
            <p class="error" *ngIf="routeError">{{ routeError }}</p><div class="actions"><button class="primary-button" [disabled]="busy">Enregistrer</button><button type="button" class="secondary-button" (click)="keywordDraft = undefined">Annuler</button></div>
          </form>
        </section>

        <section class="glass-panel panel" *ngIf="tab === 'resources'">
          <h3>Ressources Robot approuvées</h3><p class="notice">Le chemin, l’empreinte et la vérification physique sont contrôlés par le backend et ne sont pas modifiables ici.</p>
          <article class="item" *ngFor="let resource of resources"><div><strong>{{ resource.displayName }}</strong><span>{{ resource.technicalKey }}</span><small>{{ resource.relativePath }} · registre {{ resource.registryActive ? 'actif' : 'inactif' }}</small><small>Association : {{ resource.associated ? (resource.associationActive ? 'active' : 'inactive') : 'absente' }} · ordre : {{ resource.importOrder ?? '—' }} · SHA-256 : {{ resource.sha256 ? 'disponible' : 'non vérifié' }} · physique : {{ resource.physicalVerifiedAt ? 'vérifiée' : 'non vérifiée' }}</small></div><div class="item-actions"><button class="secondary-button" *ngIf="!resource.associated" eduPilotAction="CATALOG_MANAGE" [securityProject]="project?.id" (click)="associate(resource)">Associer</button><ng-container *ngIf="resource.associated"><button class="secondary-button" eduPilotAction="CATALOG_MANAGE" [securityProject]="project?.id" (click)="changeResourceOrder(resource)">Réordonner</button><button class="secondary-button" eduPilotAction="CATALOG_MANAGE" [securityProject]="project?.id" (click)="setResourceStatus(resource, !resource.associationActive)">{{ resource.associationActive ? 'Désactiver' : 'Activer' }}</button><button class="secondary-button danger" eduPilotAction="CATALOG_MANAGE" [securityProject]="project?.id" (click)="dissociate(resource)">Dissocier</button></ng-container></div></article>
        </section>

        <section class="glass-panel panel" *ngIf="tab === 'profile'">
          <form eduPilotAction="CATALOG_MANAGE" [securityProject]="project?.id" *ngIf="profileDraft" (ngSubmit)="saveProfile()"><h3>Profil Robot</h3><div class="form-grid"><label>Version du catalogue<input name="catalogVersion" required maxlength="20" [(ngModel)]="profileDraft.catalogVersion"></label><label>Test Setup<input name="setup" required maxlength="120" [(ngModel)]="profileDraft.testSetupKeyword"></label><label>Test Teardown<input name="teardown" required maxlength="120" [(ngModel)]="profileDraft.testTeardownKeyword"></label></div><p>catalogConfigured : {{ catalog.profile?.catalogConfigured }} · resourcesConfigured : {{ catalog.profile?.resourcesConfigured }}</p><p>Version validée : {{ catalog.profile?.validatedConfigurationVersion ?? '—' }} · validée le {{ (catalog.profile?.validatedAt | frenchDate) || '—' }} · activée le {{ (catalog.profile?.activatedAt | frenchDate) || '—' }}</p><div class="actions"><button class="primary-button" [disabled]="busy">Enregistrer le profil</button></div></form><p class="notice" *ngIf="!profileDraft">Le projet ne possède pas encore de profil Robot.</p>
        </section>
          </div>
        </details>
      </ng-container>
    </ng-container>
  `,
  styles: [`
    .capability-item{display:flex;align-items:center;gap:8px;min-width:0}.capability-item>.capability-card{flex:1;min-width:0}.capability-detail li{overflow-wrap:anywhere}.capability-detail li app-delete-icon{margin-left:8px;vertical-align:middle}
    :host{display:grid;gap:12px;min-width:0}.catalog-dashboard{display:flex;gap:12px;flex-wrap:wrap;align-items:center}.metric{display:grid;gap:4px;padding:12px 16px;min-width:170px}.metric strong{font-size:22px}.metric small,.catalog-guidance,.capability-description,.capability-card small{color:var(--color-text-secondary)}.catalog-status{display:flex;gap:10px;align-items:center;flex-wrap:wrap}.catalog-tabs{display:flex;gap:8px;flex-wrap:wrap}.catalog-tabs button{border:1px solid var(--color-border-separator)}.catalog-tabs button.active{background:#111;color:#fff;border-color:#111}.quick-search input{max-width:680px}.catalog-guidance{font-size:13px;margin:0}.catalog-workspace{display:grid;gap:16px;min-width:0}.catalog-workspace.has-selection{grid-template-columns:minmax(0,1fr) minmax(300px,1fr)}.capability-list{display:grid;gap:10px;align-content:start}.capability-card{display:grid;justify-items:start;justify-content:stretch;gap:8px;text-align:left;padding:16px;border:1px solid var(--color-border-separator);border-radius:12px;background:var(--color-surface);min-width:0}.capability-card.selected{border-color:var(--color-accent-indigo);background:#f4f5ff}.capability-description{display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden;white-space:normal;font-weight:400}.capability-card strong,.capability-card small{overflow-wrap:anywhere;white-space:normal}.capability-detail{padding:18px;min-width:0;overflow-wrap:anywhere}.capability-detail h2{font-size:20px}.capability-detail h3{font-size:16px;margin-top:18px}.capability-detail p,.capability-detail li{font-size:14px}.capability-detail details{margin-top:16px}.catalog-administration .tabs{margin-bottom:14px}@media(max-width:850px){.catalog-workspace.has-selection{grid-template-columns:minmax(0,1fr)}.project-picker{flex-wrap:wrap}.catalog-status{width:100%}}
    .project-picker{display:flex;align-items:center;gap:10px;margin:0 0 14px;padding:12px 16px}.project-picker label{font-weight:650}.project-picker select{max-width:360px} .summary,.panel,.notice{padding:18px}.summary{display:grid;grid-template-columns:repeat(auto-fit,minmax(150px,1fr));gap:14px}.summary div{display:grid;gap:4px}.summary small,.summary span,.item span,.item small{color:var(--color-text-secondary)}.summary strong{font-size:18px}.state,.ok{color:var(--color-status-success-text)}.warning{color:var(--color-status-warning-text);background:var(--color-status-warning-bg);padding:10px;border-radius:8px}.error{color:var(--color-status-danger-text);background:var(--color-status-danger-bg);padding:10px;border-radius:8px}.tabs{display:flex;gap:6px;flex-wrap:wrap}.tabs button{padding:9px 13px;border:0;border-radius:8px;background:transparent}.tabs button.active{color:var(--color-accent-indigo);background:#eef2ff}.panel{display:grid;gap:14px}.metrics{display:grid;grid-template-columns:repeat(auto-fit,minmax(120px,1fr));gap:10px}.metrics div{padding:12px;border:1px solid var(--color-border-separator);border-radius:9px}.metrics strong,.metrics span{display:block}.metrics strong{font-size:22px}.metrics span{color:var(--color-text-secondary);font-size:12px}.status-grid{display:flex;gap:20px;flex-wrap:wrap}.heading,.item,.actions{display:flex;align-items:center;justify-content:space-between;gap:12px}.item{padding:13px;border-top:1px solid var(--color-border-separator)}.item>div:first-child{display:grid;gap:4px;min-width:0;overflow-wrap:anywhere}.item-actions{display:flex;gap:8px;flex-wrap:wrap}.danger{color:var(--color-status-danger-text)}.editor{padding-top:18px;border-top:1px solid var(--color-border-separator)}.form-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}.form-grid label,.argument label{display:grid;gap:5px;font-weight:600}.wide{grid-column:1/-1}.check input{width:17px}.check{display:flex!important;align-items:center;gap:7px!important}.argument{display:grid;grid-template-columns:30px repeat(2,minmax(0,1fr));align-items:start;gap:10px;padding:10px;border:1px solid var(--color-border-separator);border-radius:8px;margin:8px 0}.argument-buttons{display:flex;gap:4px;flex-wrap:wrap;grid-column:1/-1}.argument-buttons button{height:34px}input,textarea,select{width:100%;padding:8px;border:1px solid var(--color-border-separator);border-radius:7px}.issues{margin:0;padding-left:20px}.issues .warning{background:none;padding:0}.local-preparation{padding:16px;border:1px solid var(--color-border-separator);border-radius:10px}.local-result{margin-top:14px}.local-result ol{padding-left:22px}.local-result li{margin:7px 0}.local-result[data-state=READY]>p:first-child{color:var(--color-status-success-text)}@media(max-width:850px){.form-grid,.argument{grid-template-columns:1fr}.wide{grid-column:auto}.item,.heading{align-items:flex-start;flex-direction:column}}
  `]
})
export class RobotCatalogComponent {
  private readonly notifications = inject(UiNotificationService);
  catalogView: 'certified' | 'knowledge' = 'certified';
  search = '';
  statusFilter: 'all' | 'active' | 'inactive' = 'all';
  resourceFilter = '';
  adminOpen = false;
  selectedKeyword?: RobotKeywordAdmin;
  private readonly security = inject(SecurityContextService);
  get canPrepareLocal(): boolean {
    const projectId = this.project?.id;
    const view = projectId ? this.security.states$.value[projectId]?.view : undefined;
    return !!projectId && view?.projectId === projectId && view.authenticationMode === 'LOCAL'
      && this.security.can('CATALOG_MANAGE', projectId);
  }
  private readonly context = inject(ProjectContextService);
  private readonly api = inject(ProjectRobotCatalogService);
  private readonly destroyRef = inject(DestroyRef);
  readonly tabs: { id: Tab; label: string }[] = [{ id: 'overview', label: 'Vue d’ensemble' }, { id: 'keywords', label: 'Mots-clés' }, { id: 'resources', label: 'Ressources Robot' }, { id: 'profile', label: 'Profil Robot' }];
  projects: TestProject[] = []; project?: TestProject; catalog?: ProjectRobotCatalog; validation?: CatalogValidation; resources: RobotResourceAdmin[] = [];
  tab: Tab = 'overview'; loading = false; busy = false; message = ''; conflict = false; keywordDraft?: KeywordDraft; profileDraft?: { catalogVersion: string; testSetupKeyword: string; testTeardownKeyword: string };
  localPreparation?: LocalCatalogPreparationResponse; localPreparationRunning = false;
  eligibility?: RobotCatalogEligibility;
  designEligibility?: RobotCatalogEligibility;

  constructor() {
    this.context.projects$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(projects => this.projects = projects);
    this.context.project$.pipe(takeUntilDestroyed(this.destroyRef), tap((project) => this.clear(project)), switchMap((project) => {
      if (!project) return EMPTY;
      this.loading = true;
      return forkJoin({ catalog: this.api.getCatalog(project.id), validation: this.api.getValidation(project.id), resources: this.api.getApprovedResources(project.id),
        eligibility: this.api.getEligibility(project.id).pipe(catchError(() => of(undefined))),
        designEligibility: this.api.getDesignEligibility(project.id).pipe(catchError(() => of(undefined))) }).pipe(
        finalize(() => this.loading = false), catchError((error) => { this.handleError(error); return EMPTY; })
      );
    })).subscribe((loaded) => {
      if (loaded.catalog.projectId !== this.project?.id) return;
      this.eligibility = loaded.eligibility?.projectId === loaded.catalog.projectId
        && loaded.eligibility.configurationVersion === loaded.catalog.configurationVersion ? loaded.eligibility : undefined;
      this.designEligibility = loaded.designEligibility?.projectId === loaded.catalog.projectId
        && loaded.designEligibility.configurationVersion === loaded.catalog.configurationVersion ? loaded.designEligibility : undefined;
      this.catalog = loaded.catalog; this.validation = loaded.validation; this.resources = loaded.resources;
      this.profileDraft = loaded.catalog.profile ? { catalogVersion: loaded.catalog.profile.catalogVersion, testSetupKeyword: loaded.catalog.profile.testSetupKeyword, testTeardownKeyword: loaded.catalog.profile.testTeardownKeyword } : undefined;
    });
  }
  get validationIsCurrent(): boolean { return !!this.catalog && this.validation?.projectId === this.catalog.projectId && this.validation.configurationVersion === this.catalog.configurationVersion; }
  get filteredKeywords(): RobotKeywordAdmin[] {
    const query = this.normalizeSearch(this.search.trim());
    return (this.catalog?.keywords ?? []).filter(keyword => (!query || this.normalizeSearch(keyword.name + ' ' + (keyword.businessDescription ?? '')).includes(query))
      && (this.statusFilter === 'all' || keyword.active === (this.statusFilter === 'active')) && (!this.resourceFilter || keyword.resourceId === this.resourceFilter));
  }
  trackKeyword(_index: number, keyword: RobotKeywordAdmin): string { return keyword.id; }
  get filterSummary(): string { return [this.search.trim() ? `Recherche : ${this.search.trim()}` : '', this.statusFilter === 'all' ? '' : this.statusFilter === 'active' ? 'Actifs' : 'Inactifs', this.resourceFilter ? this.resourceName(this.resourceFilter) : ''].filter(Boolean).join(' · ') || 'Aucun filtre supplémentaire'; }
  get selectedResource(): RobotResourceAdmin | undefined { return this.resources.find(resource => resource.id === this.selectedKeyword?.resourceId); }
  selectKeyword(keyword: RobotKeywordAdmin): void { this.selectedKeyword = keyword; }
  resetFilters(): void { this.search = ''; this.statusFilter = 'all'; this.resourceFilter = ''; }
  argumentNames(keyword: RobotKeywordAdmin): string { return keyword.arguments.map(argument => argument.name).join(', '); }
  keywordStatus(keyword: RobotKeywordAdmin): string { return !keyword.active ? 'INACTIF' : this.generationState === 'EXECUTABLE' ? 'ADMISSIBLE V4' : 'CERTIFICATION NON CONFIRMÉE'; }
  private normalizeSearch(value: string): string { return value.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLocaleLowerCase('fr-FR'); }
  get designAvailable(): boolean { return this.designEligibility?.eligible === true && this.designEligibility.status === 'DESIGN_READY'; }
  get generationState(): 'EXECUTABLE' | 'NON_EXECUTABLE' {
    return this.catalog?.state === 'ACTIVE' && this.catalog.robotConfigured
      && this.eligibility?.eligible === true && this.eligibility.status === 'ELIGIBLE'
      ? 'EXECUTABLE' : 'NON_EXECUTABLE';
  }
  get preparationBlockedMessage(): string {
    if (['RUNNER_UNAVAILABLE', 'RUNNER_TIMEOUT', 'RUNNER_HTTP_5XX'].includes(this.localPreparation?.blockedCode ?? '')) {
      return 'La certification physique V4 nécessite un Runner accessible. Le Runner est injoignable ou temporairement indisponible. Vérifiez sa disponibilité avant de relancer explicitement la préparation. Si le Runner est volontairement désactivé dans le banc E2E, un nouveau bootstrap explicite est nécessaire après expiration de l’attestation.';
    }
    return this.localPreparation?.blockedMessage ?? '';
  }
  changeProject(id: string): void {
    const project = this.projects.find(item => item.id === id);
    if (project?.id !== this.project?.id) this.context.selectProject(project);
  }
  get metrics() { return this.catalog && this.validation ? catalogMetrics(this.catalog, this.validation) : { activeKeywords: 0, associatedResources: 0, arguments: 0, errors: 0, warnings: 0 }; }
  get issues(): CatalogValidationIssue[] { return [...(this.validation?.errors ?? []), ...(this.validation?.warnings ?? [])]; }
  get activeAssociatedResources(): RobotResourceAdmin[] { return this.resources.filter((item) => item.associated && item.associationActive && item.registryActive); }
  get routeError(): string { const invalid = this.keywordDraft ? invalidRoutes(this.keywordDraft.arguments) : []; return invalid.length ? `Routes invalides : ${invalid.join(', ')}. Une route doit être relative et commencer par « / ».` : ''; }
  reload(): void { this.context.project$.next(this.context.project$.value); }
  newKeyword(): void { this.adminOpen = true; this.tab = 'keywords'; this.keywordDraft = { resourceId: this.activeAssociatedResources[0]?.id ?? '', name: '', businessDescription: '', active: true, displayOrder: this.catalog?.keywords.length ?? 0, arguments: [] }; }
  editKeyword(keyword: RobotKeywordAdmin): void { this.adminOpen = true; this.tab = 'keywords'; this.keywordDraft = { ...keyword, businessDescription: keyword.businessDescription ?? '', arguments: keyword.arguments.map((argument) => ({ ...argument, allowedValues: [...argument.allowedValues] })) }; }
  addArgument(): void { this.keywordDraft?.arguments.push({ position: this.keywordDraft.arguments.length, name: '', type: 'TEXT', maxLength: 120, required: true, allowedValues: [] }); }
  removeArgument(index: number): void { this.keywordDraft?.arguments.splice(index, 1); }
  moveArgument(index: number, delta: number): void { if (!this.keywordDraft) return; const target = index + delta; if (target < 0 || target >= this.keywordDraft.arguments.length) return; [this.keywordDraft.arguments[index], this.keywordDraft.arguments[target]] = [this.keywordDraft.arguments[target], this.keywordDraft.arguments[index]]; }
  argumentTypeChanged(argument: RobotKeywordArgumentAdmin): void { if (argument.type === 'TEXT') argument.allowedValues = []; }
  setRoutes(argument: RobotKeywordArgumentAdmin, raw: string): void { argument.allowedValues = raw.split(/[\n,]/).map((item) => item.trim()).filter(Boolean); }
  saveKeyword(): void { if (!this.keywordDraft || !this.catalog || this.routeError) return; const draft = this.keywordDraft; const payload: RobotKeywordPayload = { resourceId: draft.resourceId, name: draft.name.trim(), businessDescription: draft.businessDescription?.trim() || null, displayOrder: Number(draft.displayOrder), active: draft.active, arguments: normalizeArguments(draft.arguments), expectedConfigurationVersion: this.catalog.configurationVersion }; this.mutate(() => draft.id ? this.api.updateKeyword(this.catalog!.projectId, draft.id, payload) : this.api.createKeyword(this.catalog!.projectId, payload), 'Cette modification désactivera le catalogue jusqu’à une nouvelle validation et activation. Si ses ressources ne sont pas certifiées, sa réactivation pourra être impossible.', () => this.keywordDraft = undefined); }
  setKeywordStatus(keyword: RobotKeywordAdmin, active: boolean): void { this.mutate(() => this.api.setKeywordStatus(this.id(), keyword.id, active, this.version()), 'Cette modification désactivera le catalogue jusqu’à une nouvelle validation et activation. Si ses ressources ne sont pas certifiées, sa réactivation pourra être impossible.'); }
  deleteKeyword(keyword: RobotKeywordAdmin): void { if (!confirm(`Supprimer logiquement le mot-clé « ${keyword.name} » ?`)) return; this.mutate(() => this.api.deleteKeyword(this.id(), keyword.id, this.version()), 'Cette modification désactivera le catalogue jusqu’à une nouvelle validation et activation. Si ses ressources ne sont pas certifiées, sa réactivation pourra être impossible.'); }
  associate(resource: RobotResourceAdmin): void { this.mutate(() => this.api.associateResource(this.id(), resource.id, this.nextImportOrder(), this.version()), 'Cette modification désactivera le catalogue jusqu’à une nouvelle validation et activation. Si ses ressources ne sont pas certifiées, sa réactivation pourra être impossible.'); }
  changeResourceOrder(resource: RobotResourceAdmin): void { const raw = prompt('Nouvel ordre d’import (entier positif ou nul)', String(resource.importOrder ?? 0)); if (raw === null || !/^\d+$/.test(raw)) return; this.mutate(() => this.api.associateResource(this.id(), resource.id, Number(raw), this.version()), 'Cette modification désactivera le catalogue jusqu’à une nouvelle validation et activation. Si ses ressources ne sont pas certifiées, sa réactivation pourra être impossible.'); }
  setResourceStatus(resource: RobotResourceAdmin, active: boolean): void { this.mutate(() => this.api.setResourceStatus(this.id(), resource.id, active, this.version()), 'Cette modification désactivera le catalogue jusqu’à une nouvelle validation et activation. Si ses ressources ne sont pas certifiées, sa réactivation pourra être impossible.'); }
  dissociate(resource: RobotResourceAdmin): void { if (!confirm(`Dissocier « ${resource.displayName} » du projet ?`)) return; this.mutate(() => this.api.dissociateResource(this.id(), resource.id, this.version()), 'Cette modification désactivera le catalogue jusqu’à une nouvelle validation et activation. Si ses ressources ne sont pas certifiées, sa réactivation pourra être impossible.'); }
  saveProfile(): void { if (!this.profileDraft) return; this.mutate(() => this.api.updateProfile(this.id(), this.profileDraft!.catalogVersion, this.profileDraft!.testSetupKeyword, this.profileDraft!.testTeardownKeyword, this.version()), 'Cette modification désactivera le catalogue jusqu’à une nouvelle validation et activation. Si ses ressources ne sont pas certifiées, sa réactivation pourra être impossible.'); }
  validateCatalog(): void { this.mutate(() => this.api.validate(this.id(), this.version())); }
  activateCatalog(): void { if (!confirm('L’activation exige une validation courante et des ressources physiquement vérifiées. Continuer ?')) return; this.mutate(() => this.api.activate(this.id(), this.version())); }
  deactivateCatalog(): void { if (!confirm('Désactiver le catalogue ? La génération et l’exécution seront bloquées.')) return; this.mutate(() => this.api.deactivate(this.id(), this.version())); }
  prepareLocalCatalog(): void {
    const projectId = this.project?.id;
    if (!projectId || !this.canPrepareLocal || this.busy) return;
    this.busy = true; this.localPreparationRunning = true; this.message = ''; this.localPreparation = undefined;
    this.api.prepareLocalDemo(projectId).pipe(finalize(() => { this.busy = false; this.localPreparationRunning = false; })).subscribe({
      next: (result) => {
        if (this.project?.id !== projectId || result.projectId !== projectId) return;
        this.localPreparation = result;
        this.reload();
      },
      error: (error) => { if (this.project?.id === projectId) this.handleError(error); }
    });
  }
  resourceName(id: string): string { return this.resources.find((item) => item.id === id)?.displayName ?? 'Ressource indisponible'; }
  argumentSummary(keyword: RobotKeywordAdmin): string { return keyword.arguments.map((argument) => `${argument.name} (${argument.type})`).join(', '); }
  private mutate(operation: () => Observable<unknown>, activeWarning?: string, done?: () => void): void { if (!this.catalog || this.busy) return; if (this.catalog.state === 'ACTIVE' && activeWarning && !confirm(activeWarning)) return; const projectId = this.catalog.projectId; this.busy = true; this.message = ''; this.conflict = false; operation().pipe(takeUntilDestroyed(this.destroyRef), finalize(() => this.busy = false)).subscribe({ next: () => { if (this.project?.id !== projectId) return; done?.(); this.notifications.show('success', 'Catalogue enregistré.'); this.reload(); }, error: (error) => this.handleError(error) }); }
  private clear(project: TestProject | undefined): void { this.selectedKeyword = undefined; if (this.project?.id !== project?.id) { this.localPreparation = undefined; this.resetFilters(); this.adminOpen = false; } this.project = project; this.catalog = undefined; this.eligibility = undefined; this.designEligibility = undefined; this.validation = undefined; this.resources = []; this.keywordDraft = undefined; this.profileDraft = undefined; this.message = ''; this.conflict = false; }
  private id(): string { return this.catalog!.projectId; } private version(): number { return this.catalog!.configurationVersion; }
  private nextImportOrder(): number { return Math.max(-1, ...this.resources.filter((item) => item.associated).map((item) => item.importOrder ?? -1)) + 1; }
  private handleError(error: unknown): void { const apiError = error instanceof RobotCatalogApiError ? error : undefined; this.conflict = apiError?.code === 'CONFIGURATION_VERSION_CONFLICT'; if (apiError?.code === 'RESOURCE_IN_USE') this.message = `${apiError.message} Dépendances : ${apiError.dependencies.join(', ') || 'non précisées'}.`; else if (apiError?.code === 'RESOURCE_PHYSICAL_VERIFICATION_REQUIRED') this.message = `${apiError.message} Les ressources concernées doivent être vérifiées physiquement avant activation.`; else if (apiError?.code === 'ADMIN_TOKEN_INVALID') this.message = 'Accès administratif refusé par le serveur.'; else if (apiError?.code === 'ADMIN_API_DISABLED') this.message = 'L’administration des catalogues est désactivée par le serveur.'; else if (this.conflict) this.message = 'La configuration a été modifiée par un autre administrateur. Rechargez avant de recommencer ; vos modifications locales seront perdues.'; else if (apiError?.status === 404 || (apiError?.status ?? 0) >= 500) this.message = 'API catalogue non disponible ou backend non mis à jour.'; else this.message = apiError?.message ?? 'Le catalogue n’a pas pu être chargé ou modifié.'; }
}
