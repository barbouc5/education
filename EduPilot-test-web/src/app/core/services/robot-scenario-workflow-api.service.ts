import { RobotPlan } from '../models/robot-scenario.models';
import { DraftFromPreviewReceipt } from '../models/robot-scenario-workflow.models';
import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable, map } from 'rxjs';
import { ScenarioVersionProvenance, isScenarioVersionProvenance } from '../models/scenario-provenance.models';

import {
  PersistedRobotScenario, PersistedRobotScenarioVersion, PersistedRobotScenarioVersionSummary
} from '../models/persisted-robot-scenario.models';
import {
  BusinessValidationReceipt, BusinessValidationRequest, PublicationOperation, ScenarioBusinessReview,
  SourcePreparationReceipt, SourcePreparationRequest, ScenarioPreparationAudits
} from '../models/robot-scenario-workflow.models';
import {
  LocalWorkflowRequestOptions, localWorkflowHeaders, workflowHttpErrors,
  workflowProjectUrl, workflowScenarioUrl, workflowVersionUrl, RobotWorkflowHttpError
} from './robot-workflow-http';

/** Transport only. No permission inference, automatic validation, publication or retries. */
@Injectable({ providedIn: 'root' })
export class RobotScenarioWorkflowApiService {
  constructor(private readonly http: HttpClient) {}

  getStructuredVersion(project: string, scenario: string, version: string): Observable<StructuredVersionView> {
    return this.http.get<StructuredVersionView>(`${workflowVersionUrl(project, scenario, version)}/structured-edit`).pipe(workflowHttpErrors());
  }
  deriveVersion(project: string, scenario: string, version: string, command: StructuredVersionCommand): Observable<DraftFromPreviewReceipt> {
    return this.http.post<DraftFromPreviewReceipt>(`${workflowVersionUrl(project, scenario, version)}/derive`, command).pipe(workflowHttpErrors());
  }
  saveStructuredVersion(project: string, scenario: string, version: string, command: StructuredVersionCommand): Observable<StructuredVersionView> {
    return this.http.put<StructuredVersionView>(`${workflowVersionUrl(project, scenario, version)}/structured-edit`, command).pipe(workflowHttpErrors());
  }

  createFinalizationDraft(project: string, command: {id: string; name: string; description: string; steps?: {id: string; description: string; keywordName: string | null; arguments: string[]}[]}): Observable<DraftFromPreviewReceipt> {
    return this.http.post<DraftFromPreviewReceipt>(`${workflowProjectUrl(project)}/scenario-finalization-drafts`, command).pipe(workflowHttpErrors());
  }
  getFinalization(project: string, scenario: string, version: string): Observable<FinalizationView> {
    return this.http.get<FinalizationView>(`${workflowVersionUrl(project, scenario, version)}/finalization`).pipe(workflowHttpErrors());
  }
  saveFinalization(project: string, scenario: string, version: string, revision: number, editToken: string, document: FinalizationDocument): Observable<FinalizationView> {
    return this.http.put<FinalizationView>(`${workflowVersionUrl(project, scenario, version)}/finalization`, {revision, editToken, document}).pipe(workflowHttpErrors());
  }
  proposeFinalization(project: string, scenario: string, version: string, revision: number, editToken: string, mode: 'ALL' | 'MISSING'): Observable<FinalizationProposal> {
    return this.http.post<FinalizationProposal>(`${workflowVersionUrl(project, scenario, version)}/finalization/proposals`, {revision, editToken, mode}).pipe(workflowHttpErrors());
  }
  importFinalizationPreview(project: string, scenario: string, version: string, revision: number, editToken: string, description: string, steps: FinalizationSeed[]): Observable<FinalizationProposal> {
    return this.http.post<FinalizationProposal>(`${workflowVersionUrl(project, scenario, version)}/finalization/preview-proposals`, {revision, editToken, description, steps}).pipe(workflowHttpErrors());
  }
  acceptFinalization(project: string, scenario: string, version: string, revision: number, editToken: string, proposalId: string): Observable<FinalizationView> {
    return this.http.post<FinalizationView>(`${workflowVersionUrl(project, scenario, version)}/finalization/accept`, {revision, editToken, proposalId}).pipe(workflowHttpErrors());
  }
  compileFinalization(project: string, scenario: string, version: string, revision: number, editToken: string): Observable<FinalizationView> {
    return this.http.post<FinalizationView>(`${workflowVersionUrl(project, scenario, version)}/finalization/compile`, {revision, editToken}).pipe(workflowHttpErrors());
  }

  listScenarios(projectId: string): Observable<PersistedRobotScenario[]> {
    return this.http.get<PersistedRobotScenario[]>(`${workflowProjectUrl(projectId)}/scenarios`).pipe(workflowHttpErrors());
  }

  getScenario(projectId: string, scenarioId: string): Observable<PersistedRobotScenario> {
    return this.http.get<PersistedRobotScenario>(workflowScenarioUrl(projectId, scenarioId)).pipe(workflowHttpErrors());
  }

  listVersions(projectId: string, scenarioId: string): Observable<PersistedRobotScenarioVersionSummary[]> {
    return this.http.get<PersistedRobotScenarioVersionSummary[]>(`${workflowScenarioUrl(projectId, scenarioId)}/versions`)
      .pipe(workflowHttpErrors());
  }

  getVersion(projectId: string, scenarioId: string, versionId: string): Observable<PersistedRobotScenarioVersion> {
    return this.http.get<PersistedRobotScenarioVersion>(workflowVersionUrl(projectId, scenarioId, versionId))
      .pipe(workflowHttpErrors());
  }

  getProvenance(projectId: string, scenarioId: string, versionId: string): Observable<ScenarioVersionProvenance> {
    return this.http.get<unknown>(`${workflowVersionUrl(projectId, scenarioId, versionId)}/provenance`).pipe(workflowHttpErrors(), map(value => {
      if (!isScenarioVersionProvenance(value, projectId, scenarioId, versionId))
        throw new RobotWorkflowHttpError(0, 'PROVENANCE_CONTRACT_INVALID', 'La provenance retournée est absente ou incohérente.');
      return value;
    }));
  }

  getBusinessReview(projectId: string, scenarioId: string, versionId: string): Observable<ScenarioBusinessReview> {
    // This existing endpoint requires a current, eligible DRAFT; it is not a universal audit reader.
    return this.http.get<ScenarioBusinessReview>(`${workflowVersionUrl(projectId, scenarioId, versionId)}/business-validation/content`)
      .pipe(workflowHttpErrors());
  }

  getPreparationAudits(projectId: string, scenarioId: string, versionId: string): Observable<ScenarioPreparationAudits> {
    return this.http.get<ScenarioPreparationAudits>(`${workflowVersionUrl(projectId, scenarioId, versionId)}/preparation-audits`)
      .pipe(workflowHttpErrors());
  }

  validateBusiness(projectId: string, scenarioId: string, versionId: string, request: BusinessValidationRequest,
                   options?: LocalWorkflowRequestOptions): Observable<BusinessValidationReceipt> {
    return this.http.post<BusinessValidationReceipt>(`${workflowVersionUrl(projectId, scenarioId, versionId)}/business-validation`, {
      expectedContentHash: request.expectedContentHash, idempotencyKey: request.idempotencyKey
    }, localWorkflowHeaders(options)).pipe(workflowHttpErrors());
  }

  prepareSource(projectId: string, scenarioId: string, versionId: string, request: SourcePreparationRequest,
                options?: LocalWorkflowRequestOptions): Observable<SourcePreparationReceipt> {
    return this.http.post<SourcePreparationReceipt>(`${workflowVersionUrl(projectId, scenarioId, versionId)}/robot-source`, {
      validationId: request.validationId, expectedContentHash: request.expectedContentHash
    }, localWorkflowHeaders(options)).pipe(workflowHttpErrors());
  }

  publish(projectId: string, scenarioId: string, versionId: string,
          options?: LocalWorkflowRequestOptions): Observable<PersistedRobotScenarioVersion> {
    // Angular serializes null as NO body, not the JSON literal "null". {} is rejected by the server.
    return this.http.post<PersistedRobotScenarioVersion>(`${workflowVersionUrl(projectId, scenarioId, versionId)}/publish`,
      null, localWorkflowHeaders(options)).pipe(workflowHttpErrors());
  }

  getPublicationOperation(projectId: string, scenarioId: string, versionId: string): Observable<PublicationOperation> {
    return this.http.get<PublicationOperation>(`${workflowVersionUrl(projectId, scenarioId, versionId)}/publication-operation`)
      .pipe(workflowHttpErrors());
  }
}

export interface StructuredVersionCommand { editToken: string; idempotencyKey: string; plan?: RobotPlan; }
export interface StructuredVersionView {
  projectId: string; scenarioId: string; versionId: string; versionNumber: number; status: string;
  plan: RobotPlan; businessDescription: string; editToken: string; sourceVersionId: string | null; origin: string;
}

export interface FinalizationStep {
  id: string; description: string; keywordId: string | null; arguments: string[];
  origin: string; state: 'UNRESOLVED' | 'VALIDATED' | 'REVALIDATION_REQUIRED'; businessConfirmed: boolean;
}
export interface FinalizationDocument { name: string; description: string; steps: FinalizationStep[]; }
/** Finalization returns the project snapshot shape, whose query already filters to active V4 keywords. */
export interface FinalizationCatalogKeyword {
  id: string; resourceId: string; name: string; normalizedName: string; businessDescription: string | null;
  displayOrder: number;
  arguments: { id: string; position: number; name: string; type: 'TEXT' | 'ROUTE'; maxLength: number;
    required: boolean; allowedValues: string[] }[];
}
export interface FinalizationView {
  projectId: string; scenarioId: string; versionId: string; revision: number;
  document: FinalizationDocument; compiled: boolean; editToken: string;
  pendingProposal?: FinalizationProposal | null;
  catalog: { projectId: string; configurationVersion: number; keywords: FinalizationCatalogKeyword[] };
}
export interface FinalizationSeed { id: string; description: string; keywordName: string | null; arguments: string[]; }
export interface FinalizationProposal { id: string; revision: number; document: FinalizationDocument; mappingStatus: string; questions: string[]; }
