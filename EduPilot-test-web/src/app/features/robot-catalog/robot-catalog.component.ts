import { CommonModule } from '@angular/common';
import { Component, DestroyRef, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { EMPTY, Observable, forkJoin, switchMap, tap, catchError, finalize } from 'rxjs';

import {
  CatalogValidation, CatalogValidationIssue, ProjectRobotCatalog, RobotKeywordAdmin,
  RobotKeywordArgumentAdmin, RobotKeywordPayload, RobotResourceAdmin, catalogMetrics,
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
  imports: [CommonModule, FormsModule, PageHeaderComponent],
  template: `
    <app-page-header eyebrow="Configuration" title="Catalogues Robot"
      subtitle="Configurez les actions autorisées pour le projet sélectionné."></app-page-header>

    <section class="glass-panel notice" *ngIf="!project">
      Sélectionnez un projet dans la barre supérieure pour consulter son catalogue.
    </section>
    <ng-container *ngIf="project">
      <section class="glass-panel summary" *ngIf="catalog; else loading">
        <div><small>Projet</small><strong>{{ project.name }}</strong><span>{{ project.technicalKey }}</span></div>
        <div><small>Version configuration</small><strong>{{ catalog.configurationVersion }}</strong></div>
        <div><small>État catalogue</small><strong [class]="'state ' + catalog.state.toLowerCase()">{{ catalog.state }}</strong></div>
        <div><small>Exécution</small><strong [class]="catalog.executionState === 'EXECUTABLE' ? 'ok' : 'warning'">{{ catalog.executionState }}</strong></div>
        <div><small>Robot configuré</small><strong>{{ catalog.robotConfigured ? 'Oui' : 'Non' }}</strong></div>
      </section>
      <ng-template #loading><section class="glass-panel notice">{{ loading ? 'Chargement du catalogue…' : message }}</section></ng-template>

      <ng-container *ngIf="catalog">
        <p class="error" role="alert" *ngIf="message">{{ message }} <button *ngIf="conflict" class="secondary-button" (click)="reload()">Recharger</button></p>
        <nav class="tabs" aria-label="Sections du catalogue">
          <button *ngFor="let item of tabs" [class.active]="tab === item.id" (click)="tab = item.id">{{ item.label }}</button>
        </nav>

        <section class="glass-panel panel" *ngIf="tab === 'overview'">
          <div class="metrics"><div><strong>{{ metrics.activeKeywords }}</strong><span>Mots-clés actifs</span></div><div><strong>{{ metrics.associatedResources }}</strong><span>Ressources associées</span></div><div><strong>{{ metrics.arguments }}</strong><span>Arguments</span></div><div><strong>{{ metrics.errors }}</strong><span>Erreurs bloquantes</span></div><div><strong>{{ metrics.warnings }}</strong><span>Avertissements</span></div></div>
          <div class="status-grid"><p><b>Configuration logique :</b> {{ validation?.valid ? 'valide' : 'à corriger' }}</p><p><b>Activé :</b> {{ catalog.state === 'ACTIVE' ? 'oui' : 'non' }}</p><p><b>Exécution :</b> {{ catalog.executionState === 'EXECUTABLE' ? 'autorisée' : 'non autorisée' }}</p></div>
          <p class="warning">Une validation logique ne constitue pas une certification physique des ressources.</p>
          <div class="actions"><button class="primary-button" [disabled]="busy" (click)="validateCatalog()">Valider le catalogue</button><button class="secondary-button" [disabled]="busy" (click)="activateCatalog()">Activer</button><button class="secondary-button" [disabled]="busy || catalog.state !== 'ACTIVE'" (click)="deactivateCatalog()">Désactiver</button></div>
          <h3>Rapport de validation</h3>
          <p *ngIf="validation?.unverifiedChecks?.length" class="warning">Contrôles physiques non vérifiés : {{ validation?.unverifiedChecks?.join(', ') }}</p>
          <ul class="issues"><li *ngFor="let issue of issues" [class.warning]="issue.severity === 'WARNING'"><b>{{ issue.code }}</b> — {{ issue.path }} : {{ issue.message }}</li><li *ngIf="!issues.length">Aucune erreur ni avertissement.</li></ul>
        </section>

        <section class="glass-panel panel" *ngIf="tab === 'keywords'">
          <div class="heading"><h3>Mots-clés</h3><button class="secondary-button" (click)="newKeyword()">Nouveau mot-clé</button></div>
          <p class="notice" *ngIf="!catalog.keywords.length">Aucun mot-clé configuré.</p>
          <article class="item" *ngFor="let keyword of catalog.keywords"><div><strong>{{ keyword.name }}</strong><span>{{ keyword.businessDescription || 'Sans description métier' }}</span><small>{{ resourceName(keyword.resourceId) }} · ordre {{ keyword.displayOrder }} · {{ keyword.active ? 'actif' : 'inactif' }}</small><small *ngIf="keyword.arguments.length">{{ keyword.arguments.length }} argument(s) : {{ argumentSummary(keyword) }}</small></div><div class="item-actions"><button class="secondary-button" (click)="editKeyword(keyword)">Modifier</button><button class="secondary-button" (click)="setKeywordStatus(keyword, !keyword.active)">{{ keyword.active ? 'Désactiver' : 'Activer' }}</button><button class="secondary-button danger" (click)="deleteKeyword(keyword)">Supprimer</button></div></article>
          <form class="editor" *ngIf="keywordDraft" (ngSubmit)="saveKeyword()">
            <h3>{{ keywordDraft.id ? 'Modifier le mot-clé' : 'Créer un mot-clé' }}</h3>
            <div class="form-grid"><label>Nom<input name="keywordName" required maxlength="120" [(ngModel)]="keywordDraft.name"></label><label>Ressource approuvée<select name="keywordResource" required [(ngModel)]="keywordDraft.resourceId"><option value="">Sélectionner</option><option *ngFor="let resource of activeAssociatedResources" [value]="resource.id">{{ resource.displayName }}</option></select></label><label>Ordre<input name="keywordOrder" type="number" min="0" required [(ngModel)]="keywordDraft.displayOrder"></label><label class="check"><input name="keywordActive" type="checkbox" [(ngModel)]="keywordDraft.active"> Actif</label><label class="wide">Description métier<textarea name="keywordDescription" maxlength="1000" [(ngModel)]="keywordDraft.businessDescription"></textarea></label></div>
            <div class="heading"><h4>Arguments</h4><button type="button" class="secondary-button" (click)="addArgument()">Ajouter un argument</button></div>
            <div class="argument" *ngFor="let argument of keywordDraft.arguments; let index = index"><strong>{{ index + 1 }}</strong><label>Nom<input [name]="'argumentName' + index" required maxlength="80" [(ngModel)]="argument.name"></label><label>Type<select [name]="'argumentType' + index" [(ngModel)]="argument.type" (ngModelChange)="argumentTypeChanged(argument)"><option value="TEXT">TEXT</option><option value="ROUTE">ROUTE</option></select></label><label>Longueur max.<input [name]="'argumentLength' + index" type="number" min="1" max="200" [(ngModel)]="argument.maxLength"></label><label *ngIf="argument.type === 'ROUTE'">Routes autorisées<textarea [name]="'argumentRoutes' + index" [ngModel]="argument.allowedValues.join('\n')" (ngModelChange)="setRoutes(argument, $event)" placeholder="/cours\n/eleves"></textarea></label><div class="argument-buttons"><button type="button" (click)="moveArgument(index, -1)" [disabled]="index === 0">↑</button><button type="button" (click)="moveArgument(index, 1)" [disabled]="index === keywordDraft.arguments.length - 1">↓</button><button type="button" (click)="removeArgument(index)">Retirer</button></div></div>
            <p class="error" *ngIf="routeError">{{ routeError }}</p><div class="actions"><button class="primary-button" [disabled]="busy">Enregistrer</button><button type="button" class="secondary-button" (click)="keywordDraft = undefined">Annuler</button></div>
          </form>
        </section>

        <section class="glass-panel panel" *ngIf="tab === 'resources'">
          <h3>Ressources Robot approuvées</h3><p class="notice">Le chemin, l’empreinte et la vérification physique sont contrôlés par le backend et ne sont pas modifiables ici.</p>
          <article class="item" *ngFor="let resource of resources"><div><strong>{{ resource.displayName }}</strong><span>{{ resource.technicalKey }}</span><small>{{ resource.relativePath }} · registre {{ resource.registryActive ? 'actif' : 'inactif' }}</small><small>Association : {{ resource.associated ? (resource.associationActive ? 'active' : 'inactive') : 'absente' }} · ordre : {{ resource.importOrder ?? '—' }} · SHA-256 : {{ resource.sha256 ? 'disponible' : 'non vérifié' }} · physique : {{ resource.physicalVerifiedAt ? 'vérifiée' : 'non vérifiée' }}</small></div><div class="item-actions"><button class="secondary-button" *ngIf="!resource.associated" (click)="associate(resource)">Associer</button><ng-container *ngIf="resource.associated"><button class="secondary-button" (click)="changeResourceOrder(resource)">Réordonner</button><button class="secondary-button" (click)="setResourceStatus(resource, !resource.associationActive)">{{ resource.associationActive ? 'Désactiver' : 'Activer' }}</button><button class="secondary-button danger" (click)="dissociate(resource)">Dissocier</button></ng-container></div></article>
        </section>

        <section class="glass-panel panel" *ngIf="tab === 'profile'">
          <form *ngIf="profileDraft" (ngSubmit)="saveProfile()"><h3>Profil Robot</h3><div class="form-grid"><label>Version du catalogue<input name="catalogVersion" required maxlength="20" [(ngModel)]="profileDraft.catalogVersion"></label><label>Test Setup<input name="setup" required maxlength="120" [(ngModel)]="profileDraft.testSetupKeyword"></label><label>Test Teardown<input name="teardown" required maxlength="120" [(ngModel)]="profileDraft.testTeardownKeyword"></label></div><p>catalogConfigured : {{ catalog.profile?.catalogConfigured }} · resourcesConfigured : {{ catalog.profile?.resourcesConfigured }}</p><p>Version validée : {{ catalog.profile?.validatedConfigurationVersion ?? '—' }} · validée le {{ catalog.profile?.validatedAt || '—' }} · activée le {{ catalog.profile?.activatedAt || '—' }}</p><div class="actions"><button class="primary-button" [disabled]="busy">Enregistrer le profil</button></div></form><p class="notice" *ngIf="!profileDraft">Le projet ne possède pas encore de profil Robot.</p>
        </section>
      </ng-container>
    </ng-container>
  `,
  styles: [`
    .summary,.panel,.notice{padding:18px}.summary{display:grid;grid-template-columns:repeat(auto-fit,minmax(150px,1fr));gap:14px}.summary div{display:grid;gap:4px}.summary small,.summary span,.item span,.item small{color:var(--color-text-secondary)}.summary strong{font-size:18px}.state,.ok{color:var(--color-status-success-text)}.warning{color:var(--color-status-warning-text);background:var(--color-status-warning-bg);padding:10px;border-radius:8px}.error{color:var(--color-status-danger-text);background:var(--color-status-danger-bg);padding:10px;border-radius:8px}.tabs{display:flex;gap:6px;flex-wrap:wrap}.tabs button{padding:9px 13px;border:0;border-radius:8px;background:transparent}.tabs button.active{color:var(--color-accent-indigo);background:#eef2ff}.panel{display:grid;gap:14px}.metrics{display:grid;grid-template-columns:repeat(auto-fit,minmax(120px,1fr));gap:10px}.metrics div{padding:12px;border:1px solid var(--color-border-separator);border-radius:9px}.metrics strong,.metrics span{display:block}.metrics strong{font-size:22px}.metrics span{color:var(--color-text-secondary);font-size:12px}.status-grid{display:flex;gap:20px;flex-wrap:wrap}.heading,.item,.actions{display:flex;align-items:center;justify-content:space-between;gap:12px}.item{padding:13px;border-top:1px solid var(--color-border-separator)}.item>div:first-child{display:grid;gap:4px}.item-actions{display:flex;gap:8px;flex-wrap:wrap}.danger{color:var(--color-status-danger-text)}.editor{padding-top:18px;border-top:1px solid var(--color-border-separator)}.form-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}.form-grid label,.argument label{display:grid;gap:5px;font-weight:600}.wide{grid-column:1/-1}.check{display:flex!important;align-items:center;gap:7px!important}.argument{display:grid;grid-template-columns:30px repeat(3,minmax(110px,1fr)) minmax(160px,2fr) auto;align-items:start;gap:10px;padding:10px;border:1px solid var(--color-border-separator);border-radius:8px;margin:8px 0}.argument-buttons{display:flex;gap:4px}.argument-buttons button{height:34px}input,textarea,select{width:100%;padding:8px;border:1px solid var(--color-border-separator);border-radius:7px}.issues{margin:0;padding-left:20px}.issues .warning{background:none;padding:0}@media(max-width:850px){.form-grid,.argument{grid-template-columns:1fr}.wide{grid-column:auto}.item,.heading{align-items:flex-start;flex-direction:column}}
  `]
})
export class RobotCatalogComponent {
  private readonly context = inject(ProjectContextService);
  private readonly api = inject(ProjectRobotCatalogService);
  private readonly destroyRef = inject(DestroyRef);
  readonly tabs: { id: Tab; label: string }[] = [{ id: 'overview', label: 'Vue d’ensemble' }, { id: 'keywords', label: 'Mots-clés' }, { id: 'resources', label: 'Ressources Robot' }, { id: 'profile', label: 'Profil Robot' }];
  project?: TestProject; catalog?: ProjectRobotCatalog; validation?: CatalogValidation; resources: RobotResourceAdmin[] = [];
  tab: Tab = 'overview'; loading = false; busy = false; message = ''; conflict = false; keywordDraft?: KeywordDraft; profileDraft?: { catalogVersion: string; testSetupKeyword: string; testTeardownKeyword: string };

  constructor() {
    this.context.project$.pipe(takeUntilDestroyed(this.destroyRef), tap((project) => this.clear(project)), switchMap((project) => {
      if (!project) return EMPTY;
      this.loading = true;
      return forkJoin({ catalog: this.api.getCatalog(project.id), validation: this.api.getValidation(project.id), resources: this.api.getApprovedResources(project.id) }).pipe(
        finalize(() => this.loading = false), catchError((error) => { this.handleError(error); return EMPTY; })
      );
    })).subscribe((loaded) => {
      if (loaded.catalog.projectId !== this.project?.id) return;
      this.catalog = loaded.catalog; this.validation = loaded.validation; this.resources = loaded.resources;
      this.profileDraft = loaded.catalog.profile ? { catalogVersion: loaded.catalog.profile.catalogVersion, testSetupKeyword: loaded.catalog.profile.testSetupKeyword, testTeardownKeyword: loaded.catalog.profile.testTeardownKeyword } : undefined;
    });
  }
  get metrics() { return this.catalog && this.validation ? catalogMetrics(this.catalog, this.validation) : { activeKeywords: 0, associatedResources: 0, arguments: 0, errors: 0, warnings: 0 }; }
  get issues(): CatalogValidationIssue[] { return [...(this.validation?.errors ?? []), ...(this.validation?.warnings ?? [])]; }
  get activeAssociatedResources(): RobotResourceAdmin[] { return this.resources.filter((item) => item.associated && item.associationActive && item.registryActive); }
  get routeError(): string { const invalid = this.keywordDraft ? invalidRoutes(this.keywordDraft.arguments) : []; return invalid.length ? `Routes invalides : ${invalid.join(', ')}. Une route doit être relative et commencer par « / ».` : ''; }
  reload(): void { this.context.project$.next(this.context.project$.value); }
  newKeyword(): void { this.keywordDraft = { resourceId: this.activeAssociatedResources[0]?.id ?? '', name: '', businessDescription: '', active: true, displayOrder: this.catalog?.keywords.length ?? 0, arguments: [] }; }
  editKeyword(keyword: RobotKeywordAdmin): void { this.keywordDraft = { ...keyword, businessDescription: keyword.businessDescription ?? '', arguments: keyword.arguments.map((argument) => ({ ...argument, allowedValues: [...argument.allowedValues] })) }; }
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
  resourceName(id: string): string { return this.resources.find((item) => item.id === id)?.displayName ?? 'Ressource indisponible'; }
  argumentSummary(keyword: RobotKeywordAdmin): string { return keyword.arguments.map((argument) => `${argument.name} (${argument.type})`).join(', '); }
  private mutate(operation: () => Observable<unknown>, activeWarning?: string, done?: () => void): void { if (!this.catalog || this.busy) return; if (!this.api.hasAdminToken()) { this.message = 'Un jeton administrateur est requis pour modifier le catalogue. Configurez-le dans la page Projets.'; return; } if (this.catalog.state === 'ACTIVE' && activeWarning && !confirm(activeWarning)) return; const projectId = this.catalog.projectId; this.busy = true; this.message = ''; this.conflict = false; operation().pipe(finalize(() => this.busy = false)).subscribe({ next: () => { if (this.project?.id !== projectId) return; done?.(); this.reload(); }, error: (error) => this.handleError(error) }); }
  private clear(project: TestProject | undefined): void { this.project = project; this.catalog = undefined; this.validation = undefined; this.resources = []; this.keywordDraft = undefined; this.profileDraft = undefined; this.message = ''; this.conflict = false; }
  private id(): string { return this.catalog!.projectId; } private version(): number { return this.catalog!.configurationVersion; }
  private nextImportOrder(): number { return Math.max(-1, ...this.resources.filter((item) => item.associated).map((item) => item.importOrder ?? -1)) + 1; }
  private handleError(error: unknown): void { const apiError = error instanceof RobotCatalogApiError ? error : undefined; this.conflict = apiError?.code === 'CONFIGURATION_VERSION_CONFLICT'; if (apiError?.code === 'RESOURCE_IN_USE') this.message = `${apiError.message} Dépendances : ${apiError.dependencies.join(', ') || 'non précisées'}.`; else if (apiError?.code === 'RESOURCE_PHYSICAL_VERIFICATION_REQUIRED') this.message = `${apiError.message} Les ressources concernées doivent être vérifiées physiquement avant activation.`; else if (apiError?.code === 'ADMIN_TOKEN_INVALID') this.message = 'Jeton administrateur absent ou incorrect.'; else if (apiError?.code === 'ADMIN_API_DISABLED') this.message = 'L’administration des catalogues est désactivée par le serveur.'; else if (this.conflict) this.message = 'La configuration a été modifiée par un autre administrateur. Rechargez avant de recommencer ; vos modifications locales seront perdues.'; else if (apiError?.status === 404 || (apiError?.status ?? 0) >= 500) this.message = 'API catalogue non disponible ou backend non mis à jour.'; else this.message = apiError?.message ?? 'Le catalogue n’a pas pu être chargé ou modifié.'; }
}
