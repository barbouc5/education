export type RobotCatalogState = 'ABSENT' | 'DRAFT' | 'VALIDATED' | 'ACTIVE';
export type RobotExecutionState = 'EXECUTABLE' | 'NON_EXECUTABLE';
export type RobotArgumentType = 'TEXT' | 'ROUTE';

export interface RobotCatalogProfile {
  catalogVersion: string;
  testSetupKeyword: string;
  testTeardownKeyword: string;
  catalogConfigured: boolean;
  resourcesConfigured: boolean;
  validatedConfigurationVersion: number | null;
  validatedAt: string | null;
  activatedAt: string | null;
}

export interface RobotResourceAdmin {
  id: string;
  technicalKey: string;
  displayName: string;
  relativePath: string;
  sha256: string | null;
  physicalVerifiedAt: string | null;
  registryActive: boolean;
  associated: boolean;
  associationActive: boolean | null;
  importOrder: number | null;
}

export interface RobotKeywordArgumentAdmin {
  id?: string;
  position: number;
  name: string;
  type: RobotArgumentType;
  maxLength: number;
  required: true;
  allowedValues: string[];
}

export interface RobotKeywordAdmin {
  id: string;
  resourceId: string;
  name: string;
  normalizedName: string;
  businessDescription: string | null;
  active: boolean;
  displayOrder: number;
  arguments: RobotKeywordArgumentAdmin[];
}

export interface ProjectRobotCatalog {
  projectId: string;
  configurationVersion: number;
  state: RobotCatalogState;
  executionState: RobotExecutionState;
  robotConfigured: boolean;
  profile: RobotCatalogProfile | null;
  resources: RobotResourceAdmin[];
  keywords: RobotKeywordAdmin[];
}

export interface RobotCatalogEligibility {
  projectId: string;
  configurationVersion: number | null;
  eligible: boolean;
  status: string;
  message: string;
}

export interface CatalogValidationIssue {
  severity: 'ERROR' | 'WARNING';
  code: string;
  path: string;
  message: string;
}

export interface CatalogValidation {
  projectId: string;
  configurationVersion: number;
  valid: boolean;
  errors: CatalogValidationIssue[];
  warnings: CatalogValidationIssue[];
  unverifiedChecks: string[];
}

export interface CatalogMutationResponse {
  projectId: string;
  configurationVersion: number;
  state: RobotCatalogState;
  robotConfigured: boolean;
}

export interface CatalogValidationMutationResponse {
  catalog: CatalogMutationResponse;
  validation: CatalogValidation;
}

export interface LocalCatalogPreparationResponse {
  projectId: string;
  configurationVersion: number;
  status: 'READY' | 'BLOCKED';
  alreadyReady: boolean;
  steps: { name: string; status: string; message: string }[];
  blockedCode: string | null;
  blockedMessage: string | null;
  validation: CatalogValidation;
  catalog: ProjectRobotCatalog;
}

export interface RobotKeywordPayload {
  resourceId: string;
  name: string;
  businessDescription: string | null;
  displayOrder: number;
  active: boolean;
  arguments: Omit<RobotKeywordArgumentAdmin, 'id'>[];
  expectedConfigurationVersion: number;
}

export interface CatalogApiError {
  code?: string;
  message?: string;
  field?: string;
  path?: string;
  dependencies?: string[];
  issues?: CatalogValidationIssue[];
}

export interface CatalogMetrics {
  activeKeywords: number;
  associatedResources: number;
  arguments: number;
  errors: number;
  warnings: number;
}

export function catalogMetrics(catalog: ProjectRobotCatalog, validation: CatalogValidation): CatalogMetrics {
  return {
    activeKeywords: catalog.keywords.filter((keyword) => keyword.active).length,
    associatedResources: catalog.resources.filter((resource) => resource.associated).length,
    arguments: catalog.keywords.reduce((total, keyword) => total + keyword.arguments.length, 0),
    errors: validation.errors.length,
    warnings: validation.warnings.length
  };
}

export function normalizeArguments(argumentsList: RobotKeywordArgumentAdmin[]): Omit<RobotKeywordArgumentAdmin, 'id'>[] {
  return argumentsList.map((argument, position) => ({
    position,
    name: argument.name.trim(),
    type: argument.type,
    maxLength: Number(argument.maxLength),
    required: true,
    allowedValues: argument.type === 'ROUTE'
      ? [...new Set(argument.allowedValues.map((value) => value.trim()).filter(Boolean))]
      : []
  }));
}

export function invalidRoutes(argumentsList: RobotKeywordArgumentAdmin[]): string[] {
  return argumentsList.flatMap((argument) => argument.type === 'ROUTE'
    ? argument.allowedValues.filter((value) => !/^\/[A-Za-z0-9/_-]*$/.test(value.trim()))
    : []);
}
