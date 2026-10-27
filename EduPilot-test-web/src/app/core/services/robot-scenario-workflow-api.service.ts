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
