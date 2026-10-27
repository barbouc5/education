import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable, map } from 'rxjs';

import { BusinessAnalysisRequest, TestSpecificationResponse } from '../models/robot-specification.models';
import {
  CreateDraftFromPreviewRequest, DraftFromPreviewReceipt, RobotPlanPreviewReceipt,
  CoherentRobotPlanPreviewReceipt, isCoherentRobotPlanPreviewReceipt
} from '../models/robot-scenario-workflow.models';
import {
  LocalWorkflowRequestOptions, localWorkflowHeaders, workflowHttpErrors, workflowProjectUrl
} from './robot-workflow-http';

/** Independent calls: analyze does not persist a preview; createPreview performs its own analysis. */
@Injectable({ providedIn: 'root' })
export class RobotPlanPreviewApiService {
  constructor(private readonly http: HttpClient) {}

  analyze(projectId: string, request: BusinessAnalysisRequest,
          options?: LocalWorkflowRequestOptions): Observable<TestSpecificationResponse> {
    return this.http.post<TestSpecificationResponse>(`${workflowProjectUrl(projectId)}/test-specifications/analyze`,
      { businessRequest: request.businessRequest }, localWorkflowHeaders(options)).pipe(workflowHttpErrors());
  }

  createPreview(projectId: string, request: BusinessAnalysisRequest,
                options?: LocalWorkflowRequestOptions): Observable<RobotPlanPreviewReceipt> {
    return this.http.post<RobotPlanPreviewReceipt>(`${workflowProjectUrl(projectId)}/test-specifications/previews`,
      { businessRequest: request.businessRequest }, localWorkflowHeaders(options)).pipe(workflowHttpErrors());
  }

  /** Opt-in contract for the future coherent UI. No fallback, retry or implicit DRAFT. */
  createCoherentPreview(projectId: string, request: BusinessAnalysisRequest,
                        options?: LocalWorkflowRequestOptions): Observable<CoherentRobotPlanPreviewReceipt> {
    return this.createPreview(projectId, request, options).pipe(map(receipt => {
      if (!isCoherentRobotPlanPreviewReceipt(receipt, projectId))
        throw new RobotPlanPreviewContractError();
      return receipt;
    }));
  }

  createDraft(projectId: string, request: CreateDraftFromPreviewRequest,
              options?: LocalWorkflowRequestOptions): Observable<DraftFromPreviewReceipt> {
    // Allowlist the wire fields even when a caller passes a wider object at runtime.
    return this.http.post<DraftFromPreviewReceipt>(`${workflowProjectUrl(projectId)}/scenarios/from-preview`, {
      previewId: request.previewId, businessName: request.businessName, businessDescription: request.businessDescription
    }, localWorkflowHeaders(options)).pipe(workflowHttpErrors());
  }
}

/** Local transport mismatch, never a backend permission or certification decision. */
export class RobotPlanPreviewContractError extends Error {
  constructor() {
    super('La réponse preview ne contient pas un contrat cohérent de compréhension et de plan.');
    this.name = 'RobotPlanPreviewContractError';
  }
}
