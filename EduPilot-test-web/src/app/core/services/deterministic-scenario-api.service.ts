import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable, map } from 'rxjs';
import { DraftFromPreviewReceipt } from '../models/robot-scenario-workflow.models';
import {
  CreateDeterministicDraftRequest, CreateDeterministicPreviewRequest, DeterministicCapabilitiesResponse,
  DeterministicPreviewReceipt
} from '../models/deterministic-scenario.models';
import {
  LocalWorkflowRequestOptions, localWorkflowHeaders, workflowHttpErrors, workflowProjectUrl, RobotWorkflowHttpError
} from './robot-workflow-http';

@Injectable({ providedIn: 'root' })
export class DeterministicScenarioApiService {
  constructor(private readonly http: HttpClient) {}

  capabilities(projectId: string, options?: LocalWorkflowRequestOptions): Observable<DeterministicCapabilitiesResponse> {
    return this.http.get<unknown>(`${workflowProjectUrl(projectId)}/deterministic-capabilities`,
      localWorkflowHeaders(options)).pipe(workflowHttpErrors(), map(value => {
      if (!isCapabilities(value, projectId)) throw contractError('DETERMINISTIC_CAPABILITIES_CONTRACT_INVALID');
      return value;
    }));
  }

  createPreview(projectId: string, request: CreateDeterministicPreviewRequest,
                options?: LocalWorkflowRequestOptions): Observable<DeterministicPreviewReceipt> {
    const body: CreateDeterministicPreviewRequest = {
      name: request.name,
      ...(request.businessDescription ? { businessDescription: request.businessDescription } : {}),
      steps: request.steps.map(step => ({ capability: step.capability, parameters: { ...step.parameters } }))
    };
    return this.http.post<unknown>(`${workflowProjectUrl(projectId)}/deterministic-previews`, body,
      localWorkflowHeaders(options)).pipe(workflowHttpErrors(), map(value => {
      if (!isPreview(value, projectId)) throw contractError('DETERMINISTIC_PREVIEW_CONTRACT_INVALID');
      return value;
    }));
  }

  createDraft(projectId: string, request: CreateDeterministicDraftRequest,
              options?: LocalWorkflowRequestOptions): Observable<DraftFromPreviewReceipt> {
    return this.http.post<unknown>(`${workflowProjectUrl(projectId)}/scenarios/from-deterministic-preview`, {
      previewId: request.previewId,
      businessName: request.businessName,
      businessDescription: request.businessDescription
    }, localWorkflowHeaders(options)).pipe(workflowHttpErrors(), map(value => {
      if (!isDraftReceipt(value)) throw contractError('DETERMINISTIC_DRAFT_CONTRACT_INVALID');
      return value;
    }));
  }
}

function isObject(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}
function isStringArray(value: unknown): value is string[] {
  return Array.isArray(value) && value.every(item => typeof item === 'string');
}
function isCapabilities(value: unknown, projectId: string): value is DeterministicCapabilitiesResponse {
  return isObject(value) && value.projectId === projectId && Number.isInteger(value.catalogConfigurationVersion) &&
    typeof value.registryVersion === 'string' && Array.isArray(value.capabilities) && value.capabilities.every(capability =>
      isObject(capability) && typeof capability.id === 'string' && typeof capability.label === 'string' &&
      typeof capability.description === 'string' && Array.isArray(capability.parameters) && capability.parameters.every(parameter =>
        isObject(parameter) && typeof parameter.id === 'string' && typeof parameter.label === 'string' &&
        typeof parameter.type === 'string' && typeof parameter.required === 'boolean' &&
        Number.isInteger(parameter.maxLength) && isStringArray(parameter.allowedValues)));
}
function isPreview(value: unknown, projectId: string): value is DeterministicPreviewReceipt {
  if (!isObject(value) || typeof value.previewId !== 'string' || !value.previewId || value.projectId !== projectId ||
      value.generationMode !== 'DETERMINISTIC' || typeof value.expiresAt !== 'string' || !Number.isFinite(Date.parse(value.expiresAt)) ||
      !isObject(value.validation) || typeof value.validation.status !== 'string' || !isStringArray(value.validation.diagnostics) ||
      !isObject(value.assembly) || value.assembly.status !== 'ASSEMBLED' || value.assembly.projectId !== projectId ||
      !Number.isInteger(value.assembly.catalogConfigurationVersion) || !isObject(value.assembly.plan) ||
      !Array.isArray(value.assembly.plan.steps) || !Array.isArray(value.diagnostics)) return false;
  return value.diagnostics.every(diagnostic => isObject(diagnostic) && typeof diagnostic.code === 'string' &&
    (diagnostic.businessStepIndex === null || Number.isInteger(diagnostic.businessStepIndex)) && typeof diagnostic.message === 'string');
}
function isDraftReceipt(value: unknown): value is DraftFromPreviewReceipt {
  return isObject(value) && typeof value.scenarioId === 'string' && typeof value.versionId === 'string' &&
    Number.isInteger(value.versionNumber) && typeof value.publicationStatus === 'string';
}
function contractError(code: string): RobotWorkflowHttpError {
  return new RobotWorkflowHttpError(0, code, 'La réponse du serveur ne correspond pas au contrat attendu.');
}
